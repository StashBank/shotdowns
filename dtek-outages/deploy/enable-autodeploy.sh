#!/usr/bin/env bash
# Один раз підключає автоматичний деплой із GitHub Actions. Запуск з комп'ютера,
# де виконано gcloud auth login:
#   ./deploy/enable-autodeploy.sh
# Створює ключ, який уміє лише запускати svitlo-update, вмикає код доступу,
# деплоїть main цим ключем і кладе ключ у секрет DEPLOY_SSH_KEY.
set -euo pipefail

REPO=StashBank/shotdowns
NAME="${NAME:-svitlo}"
HOST="${HOST:-svitlo-vyshneve.duckdns.org}"
ZONE="${ZONE:-$(gcloud compute instances list --filter="name=${NAME}" --format='value(zone.basename())')}"
if [[ -z "$ZONE" || "$ZONE" == *$'\n'* ]]; then
  echo "Не знайшов одну VM «${NAME}» у проєкті $(gcloud config get-value project 2>/dev/null). Задайте NAME і ZONE." >&2
  exit 1
fi

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
ssh-keygen -q -t ed25519 -N '' -C svitlo-deploy -f "$tmp/key"

echo "1/3 Готую сервер…"
gcloud compute ssh "$NAME" --zone "$ZONE" --command "sudo PUB='$(cat "$tmp/key.pub")' bash -s" <<'REMOTE'
set -euo pipefail
ENV=/etc/svitlo.env
[[ -f /opt/svitlo/main.py && -f "$ENV" ]] || { echo "На цій VM немає Світла." >&2; exit 1; }
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

curl -fsSL https://raw.githubusercontent.com/StashBank/shotdowns/main/dtek-outages/deploy/svitlo-update.sh -o "$work/update"
bash -n "$work/update"
install -o root -g root -m 0755 "$work/update" /usr/local/sbin/svitlo-update

H=/var/lib/svitlo-deploy
id svitlo-deploy &>/dev/null || useradd --system --home-dir "$H" --shell /bin/bash svitlo-deploy
usermod -p '*' svitlo-deploy
install -d -o root -g root -m 0755 "$H" "$H/.ssh"
echo "restrict,command=\"sudo -n /usr/local/sbin/svitlo-update\" ${PUB}" > "$work/keys"
install -o root -g root -m 0644 "$work/keys" "$H/.ssh/authorized_keys"
echo 'svitlo-deploy ALL=(root) NOPASSWD: /usr/local/sbin/svitlo-update ""' > "$work/sudoers"
visudo -cqf "$work/sudoers"
install -o root -g root -m 0440 "$work/sudoers" /etc/sudoers.d/svitlo-deploy

if ! grep -qE '^APP_TOKEN=.+' "$ENV"; then
  sed -i '/^APP_TOKEN=/d' "$ENV"
  [[ -z "$(tail -c1 "$ENV")" ]] || echo >> "$ENV"
  echo "APP_TOKEN=$(/opt/svitlo/.venv/bin/python -c 'import secrets; print(secrets.token_urlsafe(9))')" >> "$ENV"
fi
echo "Код доступу: $(sed -n 's/^APP_TOKEN=//p' "$ENV")"
REMOTE

echo "2/3 Деплою…"
ssh -i "$tmp/key" -o IdentitiesOnly=yes -o IdentityAgent=none -o BatchMode=yes \
  -o StrictHostKeyChecking=accept-new -o UserKnownHostsFile="$tmp/known" "svitlo-deploy@${HOST}" </dev/null

echo "3/3 Зберігаю ключ у GitHub…"
if command -v gh >/dev/null && gh secret set DEPLOY_SSH_KEY --repo "$REPO" < "$tmp/key"; then
  :
else
  pbcopy < "$tmp/key"
  open "https://github.com/${REPO}/settings/secrets/actions/new" || true
  echo "Ключ скопійовано. На сторінці, що відкрилась, введіть назву DEPLOY_SSH_KEY,"
  echo "вставте ключ у поле Secret і натисніть Add secret."
  read -r -p "Потім натисніть Enter: " < /dev/tty
  pbcopy < /dev/null
fi
echo "Готово. Далі сервер оновлюється сам після кожного злиття в main."
