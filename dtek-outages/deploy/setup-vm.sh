#!/usr/bin/env bash
# Install Світло on a fresh Ubuntu VM. Run on the VM as root:
#   sudo bash deploy/setup-vm.sh
set -euo pipefail

APP_USER=svitlo
APP_DIR=/opt/svitlo
SRC="$(cd "$(dirname "$0")/.." && pwd)"

if [[ "$(id -u)" -ne 0 ]]; then
  echo "Run with sudo." >&2
  exit 1
fi

if ! swapon --show | grep -q '/swapfile'; then
  fallocate -l 2G /swapfile || dd if=/dev/zero of=/swapfile bs=1M count=2048
  chmod 600 /swapfile
  mkswap /swapfile
  swapon /swapfile
  grep -q '/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get install -y python3 python3-venv python3-pip nginx certbot python3-certbot-nginx rsync

if ! id "$APP_USER" &>/dev/null; then
  useradd --system --create-home --home-dir "$APP_DIR" --shell /usr/sbin/nologin "$APP_USER"
fi
mkdir -p "$APP_DIR"

rsync -a --no-owner --no-group \
  --exclude '.venv' --exclude 'data' --exclude '__pycache__' --exclude '.playwright' \
  "$SRC"/ "$APP_DIR"/
# The uploaded tree keeps the laptop user's ownership. Hand it to the app
# user before creating the venv, or python cannot write /opt/svitlo/.venv.
chown -R "$APP_USER:$APP_USER" "$APP_DIR"

sudo -u "$APP_USER" python3 -m venv "$APP_DIR/.venv"
sudo -u "$APP_USER" "$APP_DIR/.venv/bin/pip" install --upgrade pip
sudo -u "$APP_USER" "$APP_DIR/.venv/bin/pip" install -r "$APP_DIR/requirements.txt"
sudo -u "$APP_USER" "$APP_DIR/.venv/bin/playwright" install chromium
"$APP_DIR/.venv/bin/playwright" install-deps chromium

if [[ ! -f /etc/svitlo.env ]]; then
  token="$(python3 -c 'import secrets; print(secrets.token_urlsafe(18))')"
  umask 077
  cat > /etc/svitlo.env <<EOF
APP_TOKEN=${token}
PUSH_TOKEN=$(python3 -c 'import secrets; print(secrets.token_urlsafe(24))')
HEADLESS=1
CACHE_TTL=600
CHROMIUM_NO_SANDBOX=1
CHROMIUM_DISABLE_DEV_SHM=1
DB_PATH=${APP_DIR}/data/filters.db
EOF
  echo "Created /etc/svitlo.env"
  echo "APP_TOKEN=${token}"
else
  echo "Kept existing /etc/svitlo.env"
fi
chmod 600 /etc/svitlo.env

install -m 0644 "$APP_DIR/deploy/svitlo.service" /etc/systemd/system/svitlo.service
install -m 0644 "$APP_DIR/deploy/nginx-svitlo.conf" /etc/nginx/sites-available/svitlo
ln -sfn /etc/nginx/sites-available/svitlo /etc/nginx/sites-enabled/svitlo
rm -f /etc/nginx/sites-enabled/default

mkdir -p "$APP_DIR/data"
chown -R "$APP_USER:$APP_USER" "$APP_DIR"

systemctl daemon-reload
systemctl enable svitlo
systemctl restart svitlo
nginx -t
systemctl reload nginx

echo "Service: systemctl status svitlo"
echo "Access code: sudo grep APP_TOKEN /etc/svitlo.env"
