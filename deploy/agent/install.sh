#!/usr/bin/env bash
# Installs the update agent on the Raspberry Pi: sudo ./deploy/agent/install.sh (see deploy/README.md).
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
compose_file="$(cd "$here/.." && pwd)/compose.yml"
lib_dir=/usr/local/lib/nodestead-agent

install -d "$lib_dir" /etc/nodestead /var/lib/nodestead/agent /var/lib/nodestead/apk /var/lib/nodestead/proxy
# Server data (users.json): writable only by the server user of the image (uid 10001).
install -d -o 10001 -m 700 /var/lib/nodestead/data
install -m 755 "$here/nodestead-agent" "$lib_dir/nodestead-agent"
install -m 644 "$here/lib.sh" "$lib_dir/lib.sh"
ln -sf "$lib_dir/nodestead-agent" /usr/local/bin/nodestead-agent
install -m 644 "$here"/systemd/nodestead-agent-* /etc/systemd/system/
if [[ ! -f /etc/nodestead/agent.env ]]; then
  sed "s|^NODESTEAD_COMPOSE_FILE=.*|NODESTEAD_COMPOSE_FILE=$compose_file|" "$here/agent.env.example" >/etc/nodestead/agent.env
  echo "created /etc/nodestead/agent.env (compose file: $compose_file)"
fi
systemctl daemon-reload
systemctl enable --now nodestead-agent-check.timer nodestead-agent-deploy.timer nodestead-agent-app.timer
systemctl list-timers 'nodestead-agent-*'
