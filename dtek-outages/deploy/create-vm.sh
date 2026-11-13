#!/usr/bin/env bash
# Create an Always Free e2-micro in us-central1 and install Світло on it.
# Requires: gcloud auth login && gcloud config set project YOUR_PROJECT
#
#   ./deploy/create-vm.sh
#   ZONE=us-east1-b NAME=svitlo ./deploy/create-vm.sh
set -euo pipefail

NAME="${NAME:-svitlo}"
ZONE="${ZONE:-us-central1-a}"
PROJECT="${PROJECT:-$(gcloud config get-value project 2>/dev/null || true)}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"

if [[ -z "${PROJECT}" || "${PROJECT}" == "(unset)" ]]; then
  echo "Set a project first: gcloud config set project YOUR_PROJECT" >&2
  exit 1
fi

echo "Project ${PROJECT}, zone ${ZONE}, instance ${NAME}"

if ! gcloud compute firewall-rules describe default-allow-http --project "$PROJECT" &>/dev/null; then
  gcloud compute firewall-rules create default-allow-http \
    --project "$PROJECT" \
    --direction INGRESS --allow tcp:80 --target-tags http-server
fi
if ! gcloud compute firewall-rules describe default-allow-https --project "$PROJECT" &>/dev/null; then
  gcloud compute firewall-rules create default-allow-https \
    --project "$PROJECT" \
    --direction INGRESS --allow tcp:443 --target-tags https-server
fi

if ! gcloud compute instances describe "$NAME" --zone "$ZONE" --project "$PROJECT" &>/dev/null; then
  gcloud compute instances create "$NAME" \
    --project "$PROJECT" \
    --zone "$ZONE" \
    --machine-type=e2-micro \
    --image-family=ubuntu-2404-lts-amd64 \
    --image-project=ubuntu-os-cloud \
    --boot-disk-size=30GB \
    --boot-disk-type=pd-standard \
    --tags=http-server,https-server
fi

# A fresh e2-micro often needs about a minute before sshd answers. A single
# attempt during that window times out even when the SSH firewall rule exists.
echo "Waiting until SSH accepts connections..."
for attempt in $(seq 1 18); do
  if gcloud compute ssh "$NAME" --zone "$ZONE" --project "$PROJECT" \
      --ssh-flag="-o ConnectTimeout=8" --command 'true'; then
    break
  fi
  if [[ "$attempt" -eq 18 ]]; then
    echo "SSH to ${NAME} still timing out. The default-allow-ssh firewall rule must allow tcp:22." >&2
    exit 1
  fi
  echo "SSH not ready yet (attempt ${attempt}/18), retrying in 10s..."
  sleep 10
done

COPYFILE_DISABLE=1 tar -C "$ROOT" -czf - \
  --exclude .venv --exclude data --exclude __pycache__ --exclude .playwright --exclude .DS_Store \
  . | gcloud compute ssh "$NAME" --zone "$ZONE" --project "$PROJECT" \
  --command 'rm -rf ~/svitlo-src && mkdir -p ~/svitlo-src && tar -xzf - -C ~/svitlo-src'

gcloud compute ssh "$NAME" --zone "$ZONE" --project "$PROJECT" \
  --command 'sudo bash ~/svitlo-src/deploy/setup-vm.sh'

IP="$(gcloud compute instances describe "$NAME" --zone "$ZONE" --project "$PROJECT" \
  --format='get(networkInterfaces[0].accessConfigs[0].natIP)')"
echo
echo "Open http://${IP}"
echo "The page will ask for the access code printed above (APP_TOKEN)."
echo "To see it again: gcloud compute ssh ${NAME} --zone ${ZONE} --command 'sudo grep APP_TOKEN /etc/svitlo.env'"
