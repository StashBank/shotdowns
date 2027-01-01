"""Світло: міні-сервер, що читає графіки ДТЕК Київські регіональні мережі.

Сайт ДТЕК закритий WAF і CSRF, тому ми відкриваємо справжній Chromium (Playwright),
а запити до /ua/ajax робимо з контексту самої сторінки (fetch усередині браузера).
"""
from __future__ import annotations

import asyncio, hashlib, hmac, json, logging, mimetypes, os, re, secrets, sqlite3, threading, time, urllib.error, urllib.request, uuid

mimetypes.add_type("application/manifest+json", ".webmanifest")
from contextlib import asynccontextmanager, contextmanager
from datetime import datetime, timedelta
from pathlib import Path
from urllib.parse import urljoin, urlsplit
from zoneinfo import ZoneInfo

from fastapi import Body, FastAPI, HTTPException, Query, Request
from fastapi.responses import JSONResponse, RedirectResponse
from fastapi.staticfiles import StaticFiles
from playwright.async_api import async_playwright

BASE = "https://www.dtek-krem.com.ua"
PAGE = f"{BASE}/ua/shutdowns"
TZ = ZoneInfo("Europe/Kyiv")
TTL = int(os.getenv("CACHE_TTL", "600"))           # як часто оновлювати збережений графік
REFRESH_BACKOFF = 120                              # пауза після невдалого оновлення
FETCH_TIMEOUT = 45                                 # скільки чекати ДТЕК, якщо збереженого графіка ще немає
log = logging.getLogger("svitlo")
SESSION_TTL = 1800                                 # як часто перевідкривати сторінку
HEADLESS = os.getenv("HEADLESS", "1") != "0"       # HEADLESS=0, якщо WAF блокує headless
PUSH_TOKEN = os.getenv("PUSH_TOKEN", "")
# id акаунта, з телефона якого приймаємо графіки. Не нік: репозиторій публічний, а id не підробити реєстрацією.
PUSH_USER_ID = os.getenv("PUSH_USER_ID", "").strip()
# За цим деплой перевіряє, що на сервері працює саме щойно злитий код.
VERSION = hashlib.sha256(Path(__file__).read_bytes()).hexdigest()
DB_PATH = Path(os.getenv("DB_PATH", Path(__file__).resolve().parent / "data" / "filters.db"))
APK_URL = "https://github.com/StashBank/shotdowns/releases/latest/download/svitlo.apk"
NICK_RE = re.compile(r"^[\w]{2,32}$")
PW_ITERS = 120_000

AJAX_JS = """
async ({method, fields}) => {
  const token = document.querySelector('meta[name="csrf-token"]')?.content || "";
  const url = document.querySelector('meta[name="ajaxUrl"]')?.content || "/ua/ajax";
  const body = new URLSearchParams();
  body.append("method", method);
  let i = 0;
  for (const [k, v] of Object.entries(fields)) {
    body.append(`data[${i}][name]`, k);
    body.append(`data[${i}][value]`, v);
    i++;
  }
  const r = await fetch(url, {
    method: "POST", credentials: "same-origin",
    headers: {
      "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
      "X-Requested-With": "XMLHttpRequest",
      "X-CSRF-Token": token,
    },
    body,
  });
  const text = await r.text();
  try { return {ok: r.ok, status: r.status, json: JSON.parse(text)}; }
  catch (e) { return {ok: false, status: r.status, text: text.slice(0, 300)}; }
}
"""


class Dtek:
    def __init__(self):
        self.pw = self.browser = self.ctx = self.page = None
        self.opened = 0.0
        self.lock = asyncio.Lock()

    def _chromium_args(self):
        args = os.getenv("CHROMIUM_ARGS", "").split()
        if os.getenv("CHROMIUM_NO_SANDBOX", "0") == "1":
            args.append("--no-sandbox")
        if os.getenv("CHROMIUM_DISABLE_DEV_SHM", "0") == "1":
            args.append("--disable-dev-shm-usage")
        return [a for a in args if a]

    async def _launch(self):
        self.browser = await self.pw.chromium.launch(headless=HEADLESS, args=self._chromium_args())

    async def start(self):
        self.pw = await async_playwright().start()
        self.relaunched_at = 0.0
        await self._launch()

    async def _relaunch(self):
        if time.time() - self.relaunched_at < 60:
            return
        self.relaunched_at = time.time()
        for obj in (self.ctx, self.browser):
            if obj:
                try:
                    await obj.close()
                except Exception:
                    pass
        self.ctx = self.page = None
        self.opened = 0
        await self._launch()

    async def stop(self):
        if self.browser:
            await self.browser.close()
        if self.pw:
            await self.pw.stop()

    async def _open(self):
        if self.ctx:
            await self.ctx.close()
        self.ctx = await self.browser.new_context(locale="uk-UA", timezone_id="Europe/Kyiv")
        self.page = await self.ctx.new_page()
        await self.page.goto(PAGE, wait_until="domcontentloaded", timeout=60000)
        try:  # даємо WAF-скрипту час видати cookies
            await self.page.wait_for_load_state("networkidle", timeout=20000)
        except Exception:
            pass
        self.opened = time.time()

    async def ajax(self, method: str, fields: dict | None = None):
        async with self.lock:
            last = "unknown"
            for attempt in range(2):
                try:
                    if not self.page or time.time() - self.opened > SESSION_TTL:
                        await self._open()
                    res = await self.page.evaluate(AJAX_JS, {"method": method, "fields": fields or {}})
                    if res.get("ok") and res.get("json", {}).get("result", True):
                        return res["json"]
                    last = f"HTTP {res.get('status')}: {res.get('text') or res.get('json')}"
                except Exception as e:  # noqa: BLE001
                    last = repr(e)
                if attempt == 0 and "_Incapsula" in last:
                    await self._relaunch()
                self.opened = 0  # примусово перевідкрити сторінку й повторити
            if "_Incapsula" in last:
                raise HTTPException(502, "ДТЕК закрив доступ із сервера")
            raise HTTPException(502, f"DTEK не відповів: {last[:180]}")


dtek = Dtek()
_cache: dict = {}
_refreshing: set = set()
_next_refresh: dict = {}
_dtek_down_until = 0.0
_push_lock = threading.Lock()


def _cache_id(key) -> str:
    return key if isinstance(key, str) else json.dumps(list(key), ensure_ascii=False)


def _save_cache(key, payload) -> None:
    with _db() as conn:
        conn.execute(
            """INSERT INTO dtek_cache (key, payload, saved_at) VALUES (?, ?, ?)
               ON CONFLICT(key) DO UPDATE SET
                 payload = excluded.payload, saved_at = excluded.saved_at""",
            (_cache_id(key), json.dumps(payload, ensure_ascii=False), datetime.now(TZ).isoformat()),
        )


def _load_cache(key):
    with _db() as conn:
        row = conn.execute(
            "SELECT payload, saved_at FROM dtek_cache WHERE key = ?", (_cache_id(key),)
        ).fetchone()
    if row is None:
        return None
    try:
        saved = datetime.fromisoformat(row["saved_at"]).timestamp()
        payload = json.loads(row["payload"])
    except (json.JSONDecodeError, ValueError):
        return None
    _cache[key] = (saved, payload)
    return _cache[key]


def _store_cache(key, payload) -> None:
    _cache[key] = (time.time(), payload)
    _save_cache(key, payload)


def _covers_today(payload) -> bool:
    """Графік без сьогоднішньої дати не можна показувати як актуальний."""
    if not isinstance(payload, dict):
        return True
    fact = payload.get("fact")
    if not isinstance(fact, dict) or "data" not in fact:
        return True
    today = datetime.now(TZ).date()
    for ts in fact.get("data") or {}:
        try:
            if datetime.fromtimestamp(int(ts), TZ).date() == today:
                return True
        except (TypeError, ValueError, OSError):
            continue
    return False


def _schedule_refresh(key, factory) -> None:
    if key in _refreshing or time.time() < _next_refresh.get(key, 0):
        return
    _refreshing.add(key)

    async def run():
        try:
            val = await asyncio.wait_for(factory(), FETCH_TIMEOUT)
        except Exception as exc:  # noqa: BLE001
            detail = getattr(exc, "detail", None) or repr(exc)
            log.warning("ДТЕК не оновився, лишаю збережене: %s", str(detail)[:180])
            _next_refresh[key] = time.time() + REFRESH_BACKOFF
            return
        _next_refresh.pop(key, None)
        _store_cache(key, val)

    task = asyncio.create_task(run())
    task.add_done_callback(lambda _t: _refreshing.discard(key))


async def cached(key, ttl, factory):
    hit = _cache.get(key) or _load_cache(key)
    if PUSH_TOKEN and hit and _covers_today(hit[1]):
        return hit[1]
    if hit and time.time() - hit[0] < ttl and _covers_today(hit[1]):
        return hit[1]
    if hit and _covers_today(hit[1]):
        _schedule_refresh(key, factory)
        return hit[1]
    if PUSH_TOKEN:
        raise HTTPException(502, "Графік ще не надійшов з домашнього комп’ютера")
    global _dtek_down_until
    if time.time() < _dtek_down_until:
        raise HTTPException(502, "ДТЕК зараз не віддає графік на сервер")
    try:
        val = await asyncio.wait_for(factory(), FETCH_TIMEOUT)
    except Exception as exc:  # noqa: BLE001
        detail = getattr(exc, "detail", None) or repr(exc)
        log.warning("ДТЕК не оновився: %s", str(detail)[:180])
        _dtek_down_until = time.time() + REFRESH_BACKOFF
        if isinstance(exc, HTTPException):
            raise
        raise HTTPException(502, "DTEK не відповів вчасно")
    _store_cache(key, val)
    return val


@asynccontextmanager
async def lifespan(_: FastAPI):
    await dtek.start()
    yield
    await dtek.stop()


app = FastAPI(lifespan=lifespan)


class ApiError(Exception):
    def __init__(self, status: int, detail: str, code: str | None = None):
        self.status = status
        self.detail = detail
        self.code = code


@app.exception_handler(ApiError)
async def api_error_handler(_: Request, exc: ApiError):
    body = {"detail": exc.detail}
    if exc.code:
        body["code"] = exc.code
    return JSONResponse(body, status_code=exc.status)


def _init_db(conn: sqlite3.Connection) -> None:
    conn.execute(
        """CREATE TABLE IF NOT EXISTS users (
            id TEXT PRIMARY KEY,
            nickname TEXT NOT NULL,
            nickname_key TEXT NOT NULL UNIQUE,
            password_hash TEXT NOT NULL,
            created_at TEXT NOT NULL
        )"""
    )
    conn.execute(
        """CREATE TABLE IF NOT EXISTS sessions (
            token TEXT PRIMARY KEY,
            user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            created_at TEXT NOT NULL
        )"""
    )
    conn.execute("CREATE INDEX IF NOT EXISTS idx_sessions_user ON sessions(user_id)")
    conn.execute(
        """CREATE TABLE IF NOT EXISTS filters (
            id TEXT PRIMARY KEY,
            user_id TEXT REFERENCES users(id) ON DELETE CASCADE,
            name TEXT NOT NULL,
            city TEXT NOT NULL,
            street TEXT NOT NULL,
            house TEXT NOT NULL,
            notify INTEGER NOT NULL DEFAULT 1
        )"""
    )
    cols = {row[1] for row in conn.execute("PRAGMA table_info(filters)")}
    if "user_id" not in cols:
        conn.execute("ALTER TABLE filters ADD COLUMN user_id TEXT REFERENCES users(id) ON DELETE CASCADE")
    if "notify" not in cols:
        conn.execute("ALTER TABLE filters ADD COLUMN notify INTEGER NOT NULL DEFAULT 1")
    conn.execute("CREATE INDEX IF NOT EXISTS idx_filters_user ON filters(user_id)")
    conn.execute(
        """CREATE TABLE IF NOT EXISTS dtek_cache (
            key TEXT PRIMARY KEY,
            payload TEXT NOT NULL,
            saved_at TEXT NOT NULL
        )"""
    )


@contextmanager
def _db():
    DB_PATH.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(DB_PATH)
    conn.row_factory = sqlite3.Row
    try:
        conn.execute("PRAGMA foreign_keys = ON")
        conn.execute("PRAGMA busy_timeout = 5000")
        _init_db(conn)
        yield conn
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def _bearer(request: Request) -> str:
    header = request.headers.get("authorization", "")
    if header.lower().startswith("bearer "):
        return header[7:].strip()
    return ""


def user_from_request(request: Request) -> dict | None:
    token = _bearer(request)
    if not token:
        return None
    with _db() as conn:
        row = conn.execute(
            """SELECT u.id, u.nickname FROM sessions s
               JOIN users u ON u.id = s.user_id WHERE s.token = ?""",
            (token,),
        ).fetchone()
    return dict(row) if row else None


def require_user(request: Request) -> dict:
    user = user_from_request(request)
    if not user:
        raise ApiError(401, "Потрібен вхід", "auth")
    return user


def clean_nickname(raw) -> str:
    nick = str(raw or "").strip()
    if not NICK_RE.fullmatch(nick):
        raise HTTPException(400, "Нік: від 2 до 32 символів, літери, цифри або _")
    return nick


def clean_password(raw) -> str:
    password = str(raw or "")
    if not 6 <= len(password) <= 128:
        raise HTTPException(400, "Пароль має бути від 6 до 128 символів")
    return password


def hash_password(password: str) -> str:
    salt = secrets.token_bytes(16)
    dk = hashlib.pbkdf2_hmac("sha256", password.encode(), salt, PW_ITERS)
    return f"pbkdf2${salt.hex()}${dk.hex()}"


def verify_password(password: str, stored: str) -> bool:
    try:
        kind, salt_hex, hash_hex = stored.split("$")
        if kind != "pbkdf2":
            return False
        dk = hashlib.pbkdf2_hmac("sha256", password.encode(), bytes.fromhex(salt_hex), PW_ITERS)
        return hmac.compare_digest(dk.hex(), hash_hex)
    except Exception:
        return False


def _public_user(row) -> dict:
    return {"id": row["id"], "nickname": row["nickname"]}


def _new_session(conn: sqlite3.Connection, user_id: str) -> str:
    token = secrets.token_urlsafe(32)
    conn.execute(
        "INSERT INTO sessions (token, user_id, created_at) VALUES (?, ?, ?)",
        (token, user_id, datetime.now(TZ).isoformat()),
    )
    return token


def register_user(nickname: str, password: str) -> dict:
    nick = clean_nickname(nickname)
    password = clean_password(password)
    uid = str(uuid.uuid4())
    password_hash = hash_password(password)
    with _db() as conn:
        first = conn.execute("SELECT COUNT(*) FROM users").fetchone()[0] == 0
        try:
            conn.execute(
                """INSERT INTO users (id, nickname, nickname_key, password_hash, created_at)
                   VALUES (?, ?, ?, ?, ?)""",
                (uid, nick, nick.casefold(), password_hash, datetime.now(TZ).isoformat()),
            )
        except sqlite3.IntegrityError:
            raise HTTPException(409, "Такий нік уже зайнятий")
        if first:
            # Адреси, збережені до появи акаунтів, дістаються першому користувачу.
            conn.execute("UPDATE filters SET user_id = ? WHERE user_id IS NULL", (uid,))
        token = _new_session(conn, uid)
    return {"token": token, "user": {"id": uid, "nickname": nick}}


def login_user(nickname: str, password: str) -> dict:
    nick = clean_nickname(nickname)
    password = str(password or "")
    with _db() as conn:
        row = conn.execute(
            "SELECT id, nickname, password_hash FROM users WHERE nickname_key = ?",
            (nick.casefold(),),
        ).fetchone()
        stored = row["password_hash"] if row else None
        user = _public_user(row) if row else None
    if user is None or not verify_password(password, stored or ""):
        raise HTTPException(401, "Невірний нік або пароль")
    with _db() as conn:
        token = _new_session(conn, user["id"])
    return {"token": token, "user": user}


def logout_user(request: Request) -> None:
    token = _bearer(request)
    if not token:
        return
    with _db() as conn:
        conn.execute("DELETE FROM sessions WHERE token = ?", (token,))


def change_password(request: Request, current: str, new: str) -> None:
    user = require_user(request)
    new_password = clean_password(new)
    current_password = str(current or "")
    with _db() as conn:
        row = conn.execute("SELECT password_hash FROM users WHERE id = ?", (user["id"],)).fetchone()
        stored = row["password_hash"] if row else None
    if stored is None or not verify_password(current_password, stored):
        raise HTTPException(400, "Поточний пароль неправильний")
    if verify_password(new_password, stored):
        raise HTTPException(400, "Новий пароль збігається з поточним")
    password_hash = hash_password(new_password)
    token = _bearer(request)
    with _db() as conn:
        conn.execute("UPDATE users SET password_hash = ? WHERE id = ?", (password_hash, user["id"]))
        conn.execute("DELETE FROM sessions WHERE user_id = ? AND token != ?", (user["id"], token))


def _filter_fields(item: dict) -> tuple[str, str, str, str, str]:
    fid = str(item.get("id") or "").strip() or str(uuid.uuid4())
    name, city, street, house = (str(item.get(k) or "").strip() for k in ("name", "city", "street", "house"))
    if not all((name, city, street, house)):
        raise HTTPException(400, "Заповніть назву, населений пункт, вулицю і будинок")
    if len(name) > 40:
        raise HTTPException(400, "Назва задовга")
    return fid, name, city, street, house


def list_filters(user_id: str) -> list[dict]:
    with _db() as conn:
        rows = conn.execute(
            "SELECT id, name, city, street, house, notify FROM filters WHERE user_id = ? ORDER BY rowid",
            (user_id,),
        ).fetchall()
    return [_public_filter(row) for row in rows]


def _public_filter(row) -> dict:
    return {**dict(row), "notify": bool(row["notify"])}


def save_filter(user_id: str, item: dict) -> dict:
    fid, name, city, street, house = _filter_fields(item)
    # Сайт і старі версії застосунків не надсилають notify: тоді вибір лишається, яким був.
    notify = item.get("notify")
    if notify is not None and not isinstance(notify, bool):
        raise HTTPException(400, "notify має бути true або false")
    with _db() as conn:
        row = conn.execute("SELECT user_id FROM filters WHERE id = ?", (fid,)).fetchone()
        if row is not None and row["user_id"] != user_id:
            raise HTTPException(404, "Адресу не знайдено")
        conn.execute(
            """INSERT INTO filters (id, user_id, name, city, street, house, notify)
               VALUES (?, ?, ?, ?, ?, ?, COALESCE(?, 1))
               ON CONFLICT(id) DO UPDATE SET
                 name = excluded.name, city = excluded.city,
                 street = excluded.street, house = excluded.house,
                 notify = COALESCE(?, filters.notify)
               WHERE filters.user_id = excluded.user_id""",
            (fid, user_id, name, city, street, house, notify, notify),
        )
        saved = conn.execute(
            "SELECT id, name, city, street, house, notify FROM filters WHERE id = ?", (fid,)
        ).fetchone()
    return _public_filter(saved)


def delete_filter(user_id: str, fid: str) -> None:
    with _db() as conn:
        cur = conn.execute("DELETE FROM filters WHERE id = ? AND user_id = ?", (fid, user_id))
        if cur.rowcount == 0:
            raise HTTPException(404, "Адресу не знайдено")


@app.get("/api/health")
def health():
    return {"ok": True, "version": VERSION}


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


_no_redirect = urllib.request.build_opener(_NoRedirect)
_apk_link = ("", 0.0)


@app.get("/api/apk")
def apk():
    """Останній APK з GitHub Releases, але повз github.com.

    Посилання на github.com на телефоні перехоплює застосунок GitHub, і файл не
    завантажується. Тому сервер сам проходить переспрямування і віддає браузеру
    адресу файлу у сховищі GitHub. Вона діє лише кілька хвилин.
    """
    global _apk_link
    url, found = _apk_link
    if not url or time.monotonic() - found > 60:
        url = _apk_file_url()
        if url:
            _apk_link = (url, time.monotonic())
    return RedirectResponse(url or APK_URL, status_code=302, headers={"Cache-Control": "no-store"})


def _apk_file_url() -> str | None:
    url = APK_URL
    try:
        for _ in range(5):
            if urlsplit(url).hostname != "github.com":
                return url
            try:
                # Саме GET: на HEAD GitHub дає адресу, яка не працює для завантаження.
                with _no_redirect.open(url, timeout=10):
                    return None
            except urllib.error.HTTPError as e:
                target = e.headers.get("Location")
                if e.code not in (301, 302, 303, 307, 308) or not target:
                    raise
                url = urljoin(url, target)
    except OSError as e:
        log.warning("APK на GitHub: %s", e)
    return None


@app.post("/api/register")
def register(body: dict = Body(...)):
    return register_user(body.get("nickname"), body.get("password"))


@app.post("/api/login")
def login(body: dict = Body(...)):
    return login_user(body.get("nickname"), body.get("password"))


@app.post("/api/logout", status_code=204)
def logout(request: Request):
    logout_user(request)


@app.post("/api/password", status_code=204)
def password(request: Request, body: dict = Body(...)):
    change_password(request, body.get("current_password"), body.get("new_password"))


@app.get("/api/me")
def me(request: Request):
    return require_user(request)


@app.get("/api/filters")
def filters(request: Request):
    return list_filters(require_user(request)["id"])


@app.post("/api/filters")
def upsert_filter(request: Request, item: dict = Body(...)):
    return save_filter(require_user(request)["id"], item)


@app.delete("/api/filters/{fid}", status_code=204)
def remove_filter(fid: str, request: Request):
    delete_filter(require_user(request)["id"], fid)


async def streets_map() -> dict:
    data = await cached("streets", 86400, lambda: dtek.ajax("getStreets"))
    return data.get("streets") or {}


async def street_payload(city: str, street: str) -> dict:
    async def load():
        now = datetime.now(TZ).strftime("%d.%m.%Y %H:%M")
        return await dtek.ajax("getHomeNum", {"city": city, "street": street, "updateFact": now})
    return await cached(("home", city, street), TTL, load)


def queue_name(group: str | None) -> str:
    if not group:
        return "Графік"
    if group.startswith("GPV"):
        return "Черга " + group[3:]
    return group


def schedule_days(fact: dict, group: str | None) -> list[dict]:
    days = []
    for ts, groups in sorted((fact.get("data") or {}).items(), key=lambda kv: int(kv[0])):
        hours = (groups or {}).get(group) or {}
        slots = [hours.get(str(h), "yes") for h in range(1, 25)]
        days.append({"date": datetime.fromtimestamp(int(ts), TZ).strftime("%Y-%m-%d"), "slots": slots})
    return days


def normalize(resp: dict, house: str) -> dict:
    houses = resp.get("data") or {}
    info = houses.get(house)
    if info is None:
        info = next((v for k, v in houses.items() if k.strip().lower() == house.strip().lower()), None)
    if info is None:
        raise HTTPException(404, f"Будинок «{house}» не знайдено на цій вулиці")
    reason = info.get("sub_type_reason") or []
    if not isinstance(reason, list):
        reason = [reason]
    groups: list[str | None] = []
    for group in reason:
        if group and group not in groups:
            groups.append(group)
    if not groups:
        groups = [None]
    fact = resp.get("fact") or {}
    lines = [{"group": group, "name": queue_name(group), "days": schedule_days(fact, group)} for group in groups]
    now = datetime.now(TZ)
    return {
        "group": lines[0]["group"],
        "lines": lines,
        "info": {k: info.get(k) for k in ("type", "sub_type", "start_date", "end_date", "sub_type_reason")},
        "days": lines[0]["days"],
        "updated": fact.get("update"),
        "now": {"date": now.strftime("%Y-%m-%d"), "minute": now.hour * 60 + now.minute},
    }


@app.get("/api/cities")
async def cities():
    return sorted((await streets_map()).keys())


@app.get("/api/streets")
async def streets(city: str):
    return sorted((await streets_map()).get(city, []))


@app.get("/api/houses")
async def houses(city: str, street: str):
    resp = await street_payload(city, street)
    return sorted((resp.get("data") or {}).keys(), key=lambda s: (len(s), s))


def _require_push(request: Request) -> None:
    if not PUSH_TOKEN:
        raise HTTPException(503, "Прийом графіка з дому не налаштовано")
    got = request.headers.get("x-push-token", "")
    if not secrets.compare_digest(got, PUSH_TOKEN):
        raise HTTPException(401, "Немає доступу")


@app.get("/api/ingest/targets")
def ingest_targets(request: Request):
    _require_push(request)
    with _db() as conn:
        rows = conn.execute(
            "SELECT DISTINCT city, street FROM filters WHERE city != '' AND street != '' ORDER BY city, street"
        ).fetchall()
    return [{"city": row["city"], "street": row["street"]} for row in rows]


@app.post("/api/ingest")
def ingest(request: Request, body: dict = Body(...)):
    _require_push(request)
    city = str(body.get("city") or "").strip()
    street = str(body.get("street") or "").strip()
    payload = body.get("payload")
    _check_schedule(city, street, payload)
    _store_cache(("home", city, street), payload)
    global _dtek_down_until
    _dtek_down_until = 0.0
    log.info("Графік з дому збережено: %s, %s", city, street)
    return {"ok": True}


@app.post("/api/schedule")
def push_schedule(request: Request, body: dict = Body(...)):
    """Графік, який Android-застосунок щойно отримав від ДТЕК.

    Його бачать усі, а реєстрація відкрита, тож приймаємо лише від акаунта PUSH_USER_ID.
    """
    user = require_user(request)
    if not PUSH_USER_ID or user["id"] != PUSH_USER_ID:
        raise HTTPException(403, "Графіки приймаються лише від власника")
    city = str(body.get("city") or "").strip()
    street = str(body.get("street") or "").strip()
    payload = body.get("payload")
    _check_schedule(city, street, payload)
    with _db() as conn:
        own = conn.execute(
            "SELECT 1 FROM filters WHERE user_id = ? AND city = ? AND street = ? LIMIT 1",
            (user["id"], city, street),
        ).fetchone()
    if own is None:
        raise HTTPException(403, "Цієї вулиці немає у ваших адресах")
    updated = _fact_updated(payload)
    # Час із майбутнього заблокував би всі наступні оновлення з телефонів.
    if updated is None or updated > datetime.now(TZ) + timedelta(minutes=15) or not _covers_today(payload):
        raise HTTPException(400, "Графік не на сьогодні або без часу оновлення")
    key = ("home", city, street)
    with _push_lock:
        hit = _cache.get(key) or _load_cache(key)
        known = _fact_updated(hit[1]) if hit else None
        if known and known > updated:
            return {"ok": True, "stored": False}
        _store_cache(key, payload)
    log.info("Графік з телефона збережено: %s, %s", city, street)
    return {"ok": True, "stored": True}


def _fact_updated(payload) -> datetime | None:
    fact = payload.get("fact") if isinstance(payload, dict) else None
    try:
        return datetime.strptime(str(fact["update"]).strip(), "%d.%m.%Y %H:%M").replace(tzinfo=TZ)
    except (TypeError, KeyError, ValueError):
        return None


def _check_schedule(city: str, street: str, payload) -> None:
    if not city or not street or not isinstance(payload, dict):
        raise HTTPException(400, "Потрібні city, street і payload")
    fact = payload.get("fact")
    if not isinstance(fact, dict) or not isinstance(fact.get("data"), dict) or not isinstance(payload.get("data"), dict):
        raise HTTPException(400, "Це не графік ДТЕК")
    if len(json.dumps(payload)) > 1_500_000:
        raise HTTPException(413, "Графік завеликий")


@app.get("/api/lookup")
async def lookup(city: str = Query(...), street: str = Query(...), house: str = Query(...)):
    data = normalize(await street_payload(city, street), house)
    hit = _cache.get(("home", city, street))
    data["received"] = int(hit[0] * 1000) if hit else None  # коли графік потрапив на сервер
    return data


@app.get("/api/raw")  # для налагодження: сира відповідь ДТЕК
async def raw(city: str, street: str):
    return await street_payload(city, street)


app.mount("/", StaticFiles(directory=os.path.join(os.path.dirname(__file__), "static"), html=True), name="static")
