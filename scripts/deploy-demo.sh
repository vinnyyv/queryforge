#!/usr/bin/env bash
# One-shot setup of the public demo on a fresh Ubuntu VM (tested target: Oracle Cloud Always Free, Ubuntu 24.04 ARM).
# Safe to run again: it keeps an existing .env and only rebuilds and restarts the containers.
#
#   git clone https://github.com/vinnyyv/queryforge && cd queryforge
#   scripts/deploy-demo.sh [domain]
#
# domain defaults to <public-ip-with-dashes>.sslip.io, which needs no DNS setup. Pass your own (e.g. a free
# queryforge.duckdns.org pointing at this VM) for a nicer link. The Gemini API key is asked for once, hidden, and
# stored only in .env (chmod 600). Database passwords are generated; nobody needs to know them.
set -euo pipefail
cd "$(dirname "$0")/.."

log() { printf '\n==> %s\n' "$*"; }

# --- Docker -----------------------------------------------------------------------------------------------------
if ! command -v docker >/dev/null 2>&1; then
  log "Installing Docker"
  curl -fsSL https://get.docker.com | sudo sh
fi
DOCKER=(docker)
if ! docker info >/dev/null 2>&1; then
  sudo usermod -aG docker "$USER" || true
  DOCKER=(sudo docker)
fi

# --- Firewall: Oracle's Ubuntu images REJECT everything but SSH in iptables, even when the VCN allows it ------------
for port in 80 443; do
  if ! sudo iptables -C INPUT -p tcp --dport "$port" -j ACCEPT 2>/dev/null; then
    log "Opening TCP $port in iptables"
    sudo iptables -I INPUT 1 -p tcp --dport "$port" -j ACCEPT
  fi
done
sudo iptables -C INPUT -p udp --dport 443 -j ACCEPT 2>/dev/null || sudo iptables -I INPUT 1 -p udp --dport 443 -j ACCEPT
if command -v netfilter-persistent >/dev/null 2>&1; then
  sudo netfilter-persistent save >/dev/null 2>&1 || true
fi

# --- .env ---------------------------------------------------------------------------------------------------------
gen() { openssl rand -hex 24; }
if [ ! -f .env ]; then
  domain="${1:-}"
  if [ -z "$domain" ]; then
    ip="$(curl -fsS https://api.ipify.org)"
    domain="${ip//./-}.sslip.io"
  fi
  printf 'Gemini API key (input hidden): '
  read -rs gemini_key
  echo
  [ -n "$gemini_key" ] || { echo "A Gemini API key is required" >&2; exit 1; }
  umask 077
  cat > .env <<ENV
GEMINI_API_KEY=${gemini_key}
MYSQL_ROOT_PASSWORD=$(gen)
APP_DB_PASSWORD=$(gen)
BIZ_DB_PASSWORD=$(gen)
DEMO_DOMAIN=${domain}
ENV
  chmod 600 .env
  log "Wrote .env for ${domain}"
elif [ -n "${1:-}" ]; then
  sed -i "s/^DEMO_DOMAIN=.*/DEMO_DOMAIN=$1/" .env
fi
domain="$(grep '^DEMO_DOMAIN=' .env | cut -d= -f2-)"

# --- Build and start ----------------------------------------------------------------------------------------------
log "Building and starting (the first build takes several minutes)"
"${DOCKER[@]}" compose -f docker-compose.yml -f docker-compose.demo.yml up -d --build

log "Waiting for the app to answer"
for _ in $(seq 1 90); do
  if curl -fsS -o /dev/null "https://${domain}/api/demo" 2>/dev/null; then
    log "Live: https://${domain}/app/"
    exit 0
  fi
  sleep 5
done
echo "Not reachable yet. Check: ${DOCKER[*]} compose -f docker-compose.yml -f docker-compose.demo.yml logs app caddy" >&2
echo "Also check that the VCN security list allows TCP 80 and 443 from 0.0.0.0/0." >&2
exit 1
