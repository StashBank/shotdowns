#!/usr/bin/env bash
# Оновлює Світло на вже налаштованій VM до версії з GitHub (main) і вмикає код доступу.
# Запуск з комп'ютера, де виконано gcloud auth login:
#   ./deploy/update-vm.sh
# На відміну від setup-vm.sh, не чіпає nginx, тож сертифікат HTTPS лишається на місці.
set -euo pipefail

NAME="${NAME:-svitlo}"
REF="${REF:-main}"
ZONE="${ZONE:-$(gcloud compute instances list --filter="name=${NAME}" --format='value(zone.basename())')}"
if [[ -z "$ZONE" || "$ZONE" == *$'\n'* ]]; then
  echo "Не знайшов одну VM «${NAME}» у проєкті $(gcloud config get-value project 2>/dev/null). Перевірте проєкт або задайте NAME і ZONE." >&2
  exit 1
fi

gcloud compute ssh "$NAME" --zone "$ZONE" --command "sudo REF='${REF}' bash -s" <<'REMOTE'
set -euo pipefail
APP=/opt/svitlo
ENV=/etc/svitlo.env
[[ -f "$APP/main.py" && -f "$ENV" ]] || { echo "На цій VM немає Світла." >&2; exit 1; }

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
curl -fsSL "https://codeload.github.com/StashBank/shotdowns/tar.gz/${REF}" | tar -xz -C "$tmp" --strip-components=1
src="$tmp/dtek-outages"
"$APP/.venv/bin/python" -c 'import ast, sys; ast.parse(open(sys.argv[1], encoding="utf-8").read())' "$src/main.py"

healthy() {
  for _ in $(seq 1 30); do
    curl -fs -m 5 http://127.0.0.1:8000/api/health >/dev/null && return 0
    sleep 2
  done
  return 1
}

umask 077
backup="/var/backups/svitlo-$(date +%Y%m%d-%H%M%S).tgz"
mkdir -p /var/backups
tar -czf "$backup" -C / opt/svitlo/main.py opt/svitlo/static opt/svitlo/requirements.txt etc/svitlo.env

rollback() {
  trap - ERR
  echo "Не вийшло, повертаю попередню версію." >&2
  tar -xzf "$backup" -C /
  systemctl restart svitlo
  healthy && echo "Попередня версія працює." >&2
  exit 1
}
trap rollback ERR

if ! cmp -s "$src/requirements.txt" "$APP/requirements.txt"; then
  sudo -u svitlo "$APP/.venv/bin/pip" install -q -r "$src/requirements.txt"
fi
cp "$src/main.py" "$src/requirements.txt" "$APP/"
cp -r "$src/static/." "$APP/static/"
chown -R svitlo:svitlo "$APP/main.py" "$APP/requirements.txt" "$APP/static"
chmod -R u=rwX,go=rX "$APP/main.py" "$APP/requirements.txt" "$APP/static"

if ! grep -qE '^APP_TOKEN=.+' "$ENV"; then
  token="$("$APP/.venv/bin/python" -c 'import secrets; print(secrets.token_urlsafe(9))')"
  sed -i '/^APP_TOKEN=/d' "$ENV"
  # Без переведення рядка в кінці файлу новий рядок приклеївся б до останнього.
  [[ -z "$(tail -c1 "$ENV")" ]] || echo >> "$ENV"
  echo "APP_TOKEN=${token}" >> "$ENV"
fi

systemctl restart svitlo
healthy
trap - ERR
echo
echo "Готово. Код доступу: $(sed -n 's/^APP_TOKEN=//p' "$ENV")"
REMOTE
