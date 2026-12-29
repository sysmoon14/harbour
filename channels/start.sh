#!/bin/sh
# Begun as root only to be able to write to its folder, which Docker may have just made.
set -e
mkdir -p "$CONFIG"
if [ "$(id -u)" = 0 ]; then
  chown -R "$PUID:$PGID" "$CONFIG"
  exec setpriv --reuid "$PUID" --regid "$PGID" --clear-groups /opt/channels/bin/channels
fi
exec /opt/channels/bin/channels
