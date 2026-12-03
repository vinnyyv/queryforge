#!/usr/bin/env bash
# Creates the read-only account the agent uses to run generated SQL, with SELECT on the business database only.
# Runs after the Sakila scripts (10-, 11-). The password is read from the environment, never hard-coded.
#
#   BIZ_DB_PASSWORD (required)   BIZ_DB_USER (default agent_ro)   BIZ_DB (default sakila)
#
# Inside the official MySQL image the root password is in MYSQL_ROOT_PASSWORD. scripts/dev-mysql.sh sets
# QF_MYSQL_CLI to a ready-made mysql command line instead.

create_readonly_user() {
  : "${BIZ_DB_PASSWORD:?BIZ_DB_PASSWORD must be set}"
  local user="${BIZ_DB_USER:-agent_ro}" db="${BIZ_DB:-sakila}"
  esc() { printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e "s/'/''/g"; }
  local cli
  if [ -n "${QF_MYSQL_CLI:-}" ]; then
    read -r -a cli <<< "$QF_MYSQL_CLI"
  else
    cli=(mysql -uroot -p"${MYSQL_ROOT_PASSWORD:?MYSQL_ROOT_PASSWORD must be set}")
  fi
  "${cli[@]}" <<SQL
CREATE USER IF NOT EXISTS '$(esc "$user")'@'%' IDENTIFIED BY '$(esc "$BIZ_DB_PASSWORD")';
GRANT SELECT ON \`${db}\`.* TO '$(esc "$user")'@'%';
SQL
}

# Run in a subshell so that `set -e` never leaks into the MySQL image's entrypoint if this file is sourced
( set -euo pipefail; create_readonly_user )
