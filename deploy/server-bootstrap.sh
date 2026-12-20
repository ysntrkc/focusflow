#!/usr/bin/env bash
# One-time, idempotent host preparation for FocusFlow on ubuntu-server (Ubuntu 24.04).
# Run on the server: sudo bash server-bootstrap.sh
set -euo pipefail

apt-get update -q
apt-get install -y -q openjdk-25-jre-headless postgresql-common curl

if ! dpkg -s postgresql-18 >/dev/null 2>&1; then
  /usr/share/postgresql-common/pgdg/apt.postgresql.org.sh -y
  apt-get install -y -q postgresql-18
fi

# Small-host tuning; the other sites on this box need their share of 1 GB.
conf=/etc/postgresql/18/main/conf.d/focusflow.conf
cat > "$conf" <<'PG'
shared_buffers = 64MB
max_connections = 20
work_mem = 4MB
maintenance_work_mem = 32MB
effective_cache_size = 256MB
listen_addresses = 'localhost'
PG
systemctl restart postgresql

id focusflow >/dev/null 2>&1 || useradd --system --home /opt/focusflow --shell /usr/sbin/nologin focusflow
install -d -o focusflow -g focusflow -m 755 /opt/focusflow /opt/focusflow/releases /opt/focusflow/backups
install -d -o root -g focusflow -m 750 /etc/focusflow
install -d -m 755 /var/www/focusflow /var/www/focusflow-desktop

env=/etc/focusflow/focusflow.env
if [ ! -f "$env" ]; then
  db_password=$(openssl rand -hex 24)
  sudo -u postgres psql -v ON_ERROR_STOP=1 -q <<SQL
CREATE ROLE focusflow LOGIN PASSWORD '${db_password}';
CREATE DATABASE focusflow OWNER focusflow;
SQL
  umask 077
  cat > "$env" <<ENV
DB_URL=jdbc:postgresql://localhost:5432/focusflow
DB_USERNAME=focusflow
DB_PASSWORD=${db_password}
JWT_SECRET=$(openssl rand -base64 64 | tr -d '\n')
BOOTSTRAP_INVITE_CODE=$(openssl rand -base64 24 | tr '+/' '-_' | tr -d '=\n')
APP_PUBLIC_URL=https://focusflow.ysntrkc.dev
CORS_ALLOWED_ORIGINS=https://focusflow.ysntrkc.dev,tauri://localhost,https://tauri.localhost
ENV
  chown root:focusflow "$env"
  chmod 640 "$env"
fi

install -m 644 "$(dirname "$0")/focusflow.service" /etc/systemd/system/focusflow.service
systemctl daemon-reload
systemctl enable focusflow >/dev/null

# Installed once: certbot edits this file afterwards, so a re-run must not overwrite it.
install -m 644 "$(dirname "$0")/nginx-focusflow-headers.conf" /etc/nginx/snippets/focusflow-headers.conf
[ -f /etc/nginx/sites-available/focusflow.conf ] ||
  install -m 644 "$(dirname "$0")/nginx-focusflow.conf" /etc/nginx/sites-available/focusflow.conf
ln -sf /etc/nginx/sites-available/focusflow.conf /etc/nginx/sites-enabled/focusflow.conf
nginx -t
systemctl reload nginx
echo "bootstrap done"
