#!/usr/bin/env bash
# Sets up a fresh Ubuntu 24.04 server as a TuneVault music server:
#   Navidrome (music server, Subsonic API) behind Caddy (automatic HTTPS).
# Usage (as the default 'ubuntu' user):  sudo bash setup.sh
# Safe to re-run.
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive

MUSIC_DIR=/srv/music
DATA_DIR=/var/lib/navidrome
APP_DIR=/opt/navidrome

PUBLIC_IP=$(curl -fsS https://api.ipify.org || curl -fsS https://ifconfig.me)
HOST="${HOST:-${PUBLIC_IP//./-}.sslip.io}"
echo ">> Public address will be https://$HOST"

echo ">> Installing packages"
apt-get update -q
apt-get install -y -q curl jq ffmpeg caddy iptables-persistent

echo ">> Opening ports 80 and 443 in the server firewall"
for port in 80 443; do
  if ! iptables -C INPUT -p tcp -m state --state NEW --dport "$port" -j ACCEPT 2>/dev/null; then
    REJECT_LINE=$(iptables -L INPUT --line-numbers | awk '/REJECT/ {print $1; exit}')
    if [ -n "$REJECT_LINE" ]; then
      iptables -I INPUT "$REJECT_LINE" -p tcp -m state --state NEW --dport "$port" -j ACCEPT
    else
      iptables -A INPUT -p tcp -m state --state NEW --dport "$port" -j ACCEPT
    fi
  fi
done
netfilter-persistent save

echo ">> Installing Navidrome"
ARCH=$(dpkg --print-architecture)
URL=$(curl -fsS https://api.github.com/repos/navidrome/navidrome/releases/latest \
  | jq -r --arg a "linux_${ARCH}.tar.gz" '.assets[].browser_download_url | select(endswith($a))' | head -1)
[ -n "$URL" ] || { echo "Could not find a Navidrome release for $ARCH"; exit 1; }
id navidrome >/dev/null 2>&1 || useradd --system --home "$DATA_DIR" --shell /usr/sbin/nologin navidrome
mkdir -p "$APP_DIR" "$DATA_DIR" "$MUSIC_DIR"
curl -fsSL "$URL" -o /tmp/navidrome.tar.gz
tar -xzf /tmp/navidrome.tar.gz -C "$APP_DIR"
rm /tmp/navidrome.tar.gz
chown -R navidrome:navidrome "$DATA_DIR"
# Songs are uploaded by the 'ubuntu' user; Navidrome only needs to read them.
chown -R ubuntu:ubuntu "$MUSIC_DIR"
chmod 755 "$MUSIC_DIR"

cat > "$DATA_DIR/navidrome.toml" <<EOF
MusicFolder = "$MUSIC_DIR"
DataFolder = "$DATA_DIR"
Address = "127.0.0.1"
Port = 4533
BaseUrl = ""
ScanSchedule = "@every 1h"
EnableInsightsCollector = false
EnableExternalServices = false
DefaultDownsamplingFormat = "opus"
EOF
chown navidrome:navidrome "$DATA_DIR/navidrome.toml"

cat > /etc/systemd/system/navidrome.service <<EOF
[Unit]
Description=Navidrome music server
After=network-online.target
Wants=network-online.target

[Service]
User=navidrome
Group=navidrome
Type=simple
ExecStart=$APP_DIR/navidrome --configfile "$DATA_DIR/navidrome.toml"
WorkingDirectory=$DATA_DIR
TimeoutStopSec=20
KillMode=process
Restart=on-failure
ProtectSystem=full
PrivateTmp=true
NoNewPrivileges=true
ReadWritePaths=$DATA_DIR

[Install]
WantedBy=multi-user.target
EOF

echo ">> Configuring HTTPS for $HOST"
cat > /etc/caddy/Caddyfile <<EOF
$HOST {
    encode zstd gzip
    reverse_proxy 127.0.0.1:4533
}
EOF

systemctl daemon-reload
systemctl enable --now navidrome
systemctl restart caddy

echo ">> Waiting for Navidrome"
for _ in $(seq 1 30); do
  curl -fsS http://127.0.0.1:4533/ping >/dev/null 2>&1 && break
  sleep 2
done
systemctl --no-pager --lines=0 status navidrome caddy | grep -E 'Active:'
echo "$HOST" > /etc/tunevault-host
echo ">> Done. Open https://$HOST in a browser to create your account."
