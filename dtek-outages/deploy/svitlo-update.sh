#!/usr/bin/env bash
# Оновлює Світло на VM до версії з main на GitHub. Лежить на VM як
# /usr/local/sbin/svitlo-update, запускається від root через ключ деплою.
# nginx не чіпає. Вивід потрапляє у відкритий журнал GitHub Actions, тож
# сюди не можна виводити нічого з /etc/svitlo.env.
set -euo pipefail

APP=/opt/svitlo
PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
umask 077

exec 9>/run/svitlo-update.lock
flock -w 300 9

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
curl -fsSL https://codeload.github.com/StashBank/shotdowns/tar.gz/refs/heads/main | tar -xz -C "$tmp" --strip-components=1
src="$tmp/dtek-outages"
"$APP/.venv/bin/python" -c 'import ast, sys; ast.parse(open(sys.argv[1], encoding="utf-8").read())' "$src/main.py"

healthy() {
  for _ in $(seq 1 30); do
    curl -fs -m 5 http://127.0.0.1:8000/api/health >/dev/null && return 0
    sleep 2
  done
  return 1
}

tar -czf "$tmp/before.tgz" -C "$APP" main.py requirements.txt static
rollback() {
  trap - ERR
  echo "Не вийшло, повертаю попередню версію." >&2
  tar -xzf "$tmp/before.tgz" -C "$APP"
  systemctl restart svitlo
  healthy && echo "Попередня версія працює." >&2
  exit 1
}
trap rollback ERR

deps_changed=0
cmp -s "$src/requirements.txt" "$APP/requirements.txt" || deps_changed=1
cp "$src/main.py" "$src/requirements.txt" "$APP/"
cp -r "$src/static/." "$APP/static/"
chown -R svitlo:svitlo "$APP/main.py" "$APP/requirements.txt" "$APP/static"
chmod -R u=rwX,go=rX "$APP/main.py" "$APP/requirements.txt" "$APP/static"
if [[ "$deps_changed" == 1 ]]; then
  sudo -u svitlo -H "$APP/.venv/bin/pip" install -q -r "$APP/requirements.txt"
  sudo -u svitlo -H "$APP/.venv/bin/playwright" install chromium
fi

systemctl restart svitlo
healthy
trap - ERR
echo "Сервер оновлено."
