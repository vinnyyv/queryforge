#!/usr/bin/env bash
# Local MySQL 8 for QueryForge development, without Docker.
#
# Data lives in a persistent folder (default: ~/tmp/queryforge-mysql), so it survives reboots.
# Why ~/tmp: on Ubuntu the system mysqld runs under an AppArmor profile that only allows data in /var/lib/mysql,
# /tmp, /var/tmp and ~/tmp. /tmp is wiped at boot and /var/tmp is pruned, so ~/tmp is the persistent place a
# non-root user can use without editing the AppArmor profile.
#
# On first start the folder is initialised, the application database and user are created, the Sakila sample
# database is loaded from docker/mysql/init and the read-only agent account is created. Passwords come from the
# environment (see .env.example) and are only needed when that data has to be created:
#
#   APP_DB_PASSWORD   BIZ_DB_PASSWORD
#
#   scripts/dev-mysql.sh start | stop | status
#
# Overrides: QF_MYSQL_DATA (data folder), QF_MYSQL_PORT (default 3307), QF_MYSQL_SOCK (default /tmp/qp-mysql.sock),
#            APP_DB_NAME (default queryforge), APP_DB_USER (default queryforge)
set -euo pipefail

DATA="${QF_MYSQL_DATA:-$HOME/tmp/queryforge-mysql}"
PORT="${QF_MYSQL_PORT:-3307}"
SOCK="${QF_MYSQL_SOCK:-/tmp/qp-mysql.sock}"
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
INIT_DIR="$ROOT_DIR/docker/mysql/init"
CLI="mysql --no-defaults -S $SOCK -uroot"

running() { mysqladmin --no-defaults -S "$SOCK" -uroot ping >/dev/null 2>&1; }

esc() { printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e "s/'/''/g"; }

# True when the application database, the sample database and the read-only account all exist already
initialized() {
  local app_db="${APP_DB_NAME:-queryforge}" ro_user="${BIZ_DB_USER:-agent_ro}" n
  n=$($CLI -N -e "SELECT (SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name IN ('$app_db', 'sakila')) \
                         + (SELECT COUNT(*) FROM mysql.user WHERE user = '$ro_user')" 2>/dev/null || echo 0)
  [ "$n" -ge 3 ]
}

load_initial_data() {
  : "${APP_DB_PASSWORD:?Set APP_DB_PASSWORD, then run start again (see .env.example)}"
  : "${BIZ_DB_PASSWORD:?Set BIZ_DB_PASSWORD, then run start again (see .env.example)}"
  local app_db="${APP_DB_NAME:-queryforge}" app_user="${APP_DB_USER:-queryforge}"
  echo "Creating application database and user"
  $CLI <<SQL
CREATE DATABASE IF NOT EXISTS \`${app_db}\` DEFAULT CHARACTER SET utf8mb4;
CREATE USER IF NOT EXISTS '$(esc "$app_user")'@'%' IDENTIFIED BY '$(esc "$APP_DB_PASSWORD")';
GRANT ALL PRIVILEGES ON \`${app_db}\`.* TO '$(esc "$app_user")'@'%';
SQL
  for f in "$INIT_DIR"/*; do
    case "$f" in
      *.sql) echo "Loading $(basename "$f")"; $CLI < "$f" ;;
      *.sh)  echo "Running $(basename "$f")"; QF_MYSQL_CLI="$CLI" bash "$f" ;;
    esac
  done
}

start() {
  if running; then
    echo "MySQL already running on port $PORT (socket $SOCK)"
  else
    if [ ! -d "$DATA/mysql" ]; then
      echo "Initialising a new data folder at $DATA"
      mkdir -p "$DATA"
      mysqld --no-defaults --initialize-insecure --datadir="$DATA" --log-error="$DATA/init.err"
    fi
    mysqld --no-defaults --datadir="$DATA" --socket="$SOCK" --port="$PORT" --bind-address=127.0.0.1 \
      --mysqlx=0 --pid-file="$DATA/mysqld.pid" --log-error="$DATA/mysqld.err" --daemonize >/dev/null
    for _ in $(seq 1 30); do running && break; sleep 1; done
    running || { echo "MySQL did not start; see $DATA/mysqld.err" >&2; exit 1; }
  fi
  # Safe to repeat: loads the databases only when something is missing (for example after an interrupted first start)
  if ! initialized; then load_initial_data; fi
  echo "MySQL running on 127.0.0.1:$PORT (data: $DATA)"
}

stop() {
  if running; then mysqladmin --no-defaults -S "$SOCK" -uroot shutdown && echo "MySQL stopped"; else echo "MySQL is not running"; fi
}

status() {
  if running; then echo "running on 127.0.0.1:$PORT (data: $DATA)"; else echo "stopped (data: $DATA)"; fi
}

case "${1:-status}" in
  start) start ;;
  stop) stop ;;
  status) status ;;
  *) echo "usage: $0 start|stop|status" >&2; exit 2 ;;
esac
