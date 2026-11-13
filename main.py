"""Світло: міні-сервер, що читає графіки ДТЕК Київські регіональні мережі.

Сайт ДТЕК закритий WAF і CSRF, тому ми відкриваємо справжній Chromium (Playwright),
а запити до /ua/ajax робимо з контексту самої сторінки (fetch усередині браузера).
"""
from __future__ import annotations

import asyncio, os, time
from contextlib import asynccontextmanager
from datetime import datetime
from zoneinfo import ZoneInfo

from fastapi import FastAPI, HTTPException, Query
from fastapi.staticfiles import StaticFiles
from playwright.async_api import async_playwright

BASE = "https://www.dtek-krem.com.ua"
PAGE = f"{BASE}/ua/shutdowns"
TZ = ZoneInfo("Europe/Kyiv")
TTL = int(os.getenv("CACHE_TTL", "600"))          # кеш графіка, секунди
SESSION_TTL = 1800                                 # як часто перевідкривати сторінку
HEADLESS = os.getenv("HEADLESS", "1") != "0"       # HEADLESS=0, якщо WAF блокує headless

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

    async def start(self):
        self.pw = await async_playwright().start()
        self.browser = await self.pw.chromium.launch(headless=HEADLESS)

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
            for _ in range(2):
                try:
                    if not self.page or time.time() - self.opened > SESSION_TTL:
                        await self._open()
                    res = await self.page.evaluate(AJAX_JS, {"method": method, "fields": fields or {}})
                    if res.get("ok") and res.get("json", {}).get("result", True):
                        return res["json"]
                    last = f"HTTP {res.get('status')}: {res.get('text') or res.get('json')}"
                except Exception as e:  # noqa: BLE001
                    last = repr(e)
                self.opened = 0  # примусово перевідкрити сторінку й повторити
            raise HTTPException(502, f"DTEK не відповів: {last}")


dtek = Dtek()
_cache: dict = {}


async def cached(key, ttl, factory):
    hit = _cache.get(key)
    if hit and time.time() - hit[0] < ttl:
        return hit[1]
    val = await factory()
    _cache[key] = (time.time(), val)
    return val


@asynccontextmanager
async def lifespan(_: FastAPI):
    await dtek.start()
    yield
    await dtek.stop()


app = FastAPI(lifespan=lifespan)


async def streets_map() -> dict:
    data = await cached("streets", 86400, lambda: dtek.ajax("getStreets"))
    return data.get("streets") or {}


async def street_payload(city: str, street: str) -> dict:
    async def load():
        now = datetime.now(TZ).strftime("%d.%m.%Y %H:%M")
        return await dtek.ajax("getHomeNum", {"city": city, "street": street, "updateFact": now})
    return await cached(("home", city, street), TTL, load)


def normalize(resp: dict, house: str) -> dict:
    houses = resp.get("data") or {}
    info = houses.get(house)
    if info is None:
        info = next((v for k, v in houses.items() if k.strip().lower() == house.strip().lower()), None)
    if info is None:
        raise HTTPException(404, f"Будинок «{house}» не знайдено на цій вулиці")
    reason = info.get("sub_type_reason") or []
    group = reason[0] if reason else None
    days = []
    fact = resp.get("fact") or {}
    for ts, groups in sorted((fact.get("data") or {}).items(), key=lambda kv: int(kv[0])):
        hours = (groups or {}).get(group) or {}
        slots = [hours.get(str(h), "yes") for h in range(1, 25)]
        days.append({"date": datetime.fromtimestamp(int(ts), TZ).strftime("%Y-%m-%d"), "slots": slots})
    now = datetime.now(TZ)
    return {
        "group": group,
        "info": {k: info.get(k) for k in ("type", "sub_type", "start_date", "end_date", "sub_type_reason")},
        "days": days,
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


@app.get("/api/lookup")
async def lookup(city: str = Query(...), street: str = Query(...), house: str = Query(...)):
    return normalize(await street_payload(city, street), house)


@app.get("/api/raw")  # для налагодження: сира відповідь ДТЕК
async def raw(city: str, street: str):
    return await street_payload(city, street)


app.mount("/", StaticFiles(directory=os.path.join(os.path.dirname(__file__), "static"), html=True), name="static")
