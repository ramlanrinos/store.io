#!/bin/bash
# Runs once, on the first start of an EMPTY data volume (official mysql image behaviour).
# Creates one database and one user per service. Each user may only use its own database,
# so a service cannot read another service's tables (ADR-0001).
set -euo pipefail

create_service_db() {
  local prefix="$1"
  local db_var="${prefix}_DB_NAME" user_var="${prefix}_DB_USER" pass_var="${prefix}_DB_PASSWORD"
  local db="${!db_var}" user="${!user_var}" pass="${!pass_var}"

  echo "init-databases: creating database '${db}' and user '${user}'"
  mysql -uroot -p"${MYSQL_ROOT_PASSWORD}" <<SQL
CREATE DATABASE IF NOT EXISTS \`${db}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER IF NOT EXISTS '${user}'@'%' IDENTIFIED BY '${pass}';
GRANT ALL PRIVILEGES ON \`${db}\`.* TO '${user}'@'%';
SQL
}

for prefix in AUTH CATALOG CART ORDER PAYMENT; do
  create_service_db "$prefix"
done
mysql -uroot -p"${MYSQL_ROOT_PASSWORD}" -e "FLUSH PRIVILEGES;"
