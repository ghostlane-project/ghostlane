#!/usr/bin/env bash
# Starts one panel in its newest release on a machine that is thrown away
# afterwards, and says which version it is and where it listens.
set -euo pipefail

panel=${1:?which panel}
answers() { # url [curl arguments]
  local url=$1; shift
  for _ in $(seq 1 60); do
    curl -sk -o /dev/null --max-time 5 "$@" "$url" && return 0
    sleep 1
  done
  echo "no answer from $url"; return 1
}
version_of() { docker image inspect "$1" --format '{{index .Config.Labels "org.opencontainers.image.version"}} {{.Created}} {{index .RepoDigests 0}}'; }

case $panel in
  s-ui)
    docker run -d --name panel --network host alireza7/s-ui
    answers http://127.0.0.1:2095/app/
    version_of alireza7/s-ui
    docker exec panel ./sui -v || true
    ;;
  3x-ui)
    docker run -d --name panel --network host ghcr.io/mhsanaei/3x-ui:latest
    answers http://127.0.0.1:2053/ || true
    version_of ghcr.io/mhsanaei/3x-ui:latest
    ;;
  rospanel)
    docker run -d --name panel --network host --cap-add NET_ADMIN --device /dev/net/tun -v rospanel-data:/data ghcr.io/appsganin/rospanel:latest
    answers https://127.0.0.1/rospanel/
    version_of ghcr.io/appsganin/rospanel:latest
    ;;
  remnawave)
    docker pull -q remnawave/backend:latest; docker pull -q remnawave/node:latest; docker pull -q postgres:18.4; docker pull -q valkey/valkey:9-alpine
    version_of remnawave/backend:latest
    version_of remnawave/node:latest
    curl -fsSL https://raw.githubusercontent.com/remnawave/backend/main/.env.sample | sed 's/=.*//' | tr '\n' ' '
    ;;
esac
echo "--- what it says"
docker logs panel 2>&1 | head -60 | cut -c1-240 || true
echo "--- where it listens"
sudo ss -Hltnup | awk '{print $1, $5, $7}' | sort | head -40
