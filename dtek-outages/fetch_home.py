#!/usr/bin/env python3
"""Читає графіки ДТЕК з домашньої мережі і надсилає їх на сервер Світла.

Запуск: .venv/bin/python fetch_home.py
Адреса сервера і ключ лежать у fetch.local.env поруч із цим файлом.
"""
from __future__ import annotations

import json
import os
import sys
import urllib.error
import urllib.request
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo

from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parent
PAGE = "https://www.dtek-krem.com.ua/ua/shutdowns"
TZ = ZoneInfo("Europe/Kyiv")
DEFAULT_TARGETS = [
    ("м. Вишневе", "вул. Південна"),
    ("м. Вишневе", "вул. Балукова"),
    ("м. Вишневе", "вул. Чорновола В’ячеслава"),
    ("с. Крюківщина", "вул. Одеська"),
]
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
  catch (e) { return {ok: false, status: r.status, text: text.slice(0, 180)}; }
}
"""


def load_env() -> None:
    path = ROOT / "fetch.local.env"
    if not path.exists():
        sys.exit(f"Немає {path.name}. Там мають бути SERVER і PUSH_TOKEN.")
    for line in path.read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        os.environ.setdefault(key.strip(), value.strip())


def request(method: str, url: str, token: str, body: dict | None = None) -> tuple[int, object]:
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("X-Push-Token", token)
    if body is not None:
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, timeout=30) as res:
            return res.status, json.loads(res.read().decode())
    except urllib.error.HTTPError as exc:
        detail = exc.read().decode(errors="replace")[:180]
        raise SystemExit(f"{method} {url} -> {exc.code}: {detail}") from exc


def targets(server: str, token: str) -> list[tuple[str, str]]:
    try:
        status, payload = request("GET", f"{server}/api/ingest/targets", token)
    except SystemExit as exc:
        print(exc)
        payload = None
        status = 0
    rows = payload if status == 200 and isinstance(payload, list) else []
    found = [(str(row["city"]), str(row["street"])) for row in rows if row.get("city") and row.get("street")]
    return found or DEFAULT_TARGETS


def open_page(page) -> None:
    page.goto(PAGE, wait_until="domcontentloaded", timeout=60000)
    page.wait_for_timeout(3000)
    try:
        page.wait_for_selector('meta[name="csrf-token"]', state="attached", timeout=20000)
    except Exception:
        page.reload(wait_until="domcontentloaded", timeout=30000)
        page.wait_for_timeout(3000)
        page.wait_for_selector('meta[name="csrf-token"]', state="attached", timeout=20000)


def fetch_street(page, city: str, street: str) -> dict:
    now = datetime.now(TZ).strftime("%d.%m.%Y %H:%M")
    res = page.evaluate(AJAX_JS, {"method": "getHomeNum", "fields": {"city": city, "street": street, "updateFact": now}})
    if not (res.get("ok") and isinstance(res.get("json"), dict) and res["json"].get("result", True)):
        raise RuntimeError(f"ДТЕК не відповів: {res.get('status')} {str(res.get('text') or res.get('json'))[:120]}")
    payload = res["json"]
    fact = payload.get("fact") if isinstance(payload.get("fact"), dict) else {}
    if not isinstance(fact.get("data"), dict) or not isinstance(payload.get("data"), dict):
        raise RuntimeError("у відповіді немає графіка")
    return payload


def main() -> None:
    load_env()
    server = os.environ.get("SERVER", "https://svitlo-vyshneve.duckdns.org").rstrip("/")
    token = os.environ.get("PUSH_TOKEN", "")
    if not token:
        sys.exit("У fetch.local.env немає PUSH_TOKEN.")
    streets = targets(server, token)
    print(f"Вулиць: {len(streets)}")
    ok = 0
    with sync_playwright() as pw:
        browser = pw.chromium.launch(headless=True)
        context = browser.new_context(
            locale="uk-UA",
            timezone_id="Europe/Kyiv",
            user_agent=(
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) "
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            ),
        )
        page = context.new_page()
        open_page(page)
        for city, street in streets:
            label = f"{city}, {street}"
            try:
                payload = fetch_street(page, city, street)
            except Exception as exc:
                print(f"не вдалося: {label}: {exc}")
                continue
            days = sorted(payload["fact"]["data"])
            request("POST", f"{server}/api/ingest", token, {"city": city, "street": street, "payload": payload})
            ok += 1
            print(f"надіслано: {label}, днів у графіку {len(days)}, оновлено {payload['fact'].get('update')}")
        browser.close()
    if ok == 0:
        sys.exit("Жоден графік не надіслано.")
    print(f"Готово: {ok} з {len(streets)}")


if __name__ == "__main__":
    main()
