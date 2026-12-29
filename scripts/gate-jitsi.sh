#!/usr/bin/env bash
# gate-jitsi.sh up | logs   A Jitsi Meet of the gate's own, inside the job.
#
# The live gate's Jitsi leg needs a server that lets a guest in and is there
# every time. This one starts on the runner itself (docker-jitsi-meet at a
# fixed release), lives for the job and goes with it: no server to keep, no
# address to withhold, no secret.
#
# `up` prints nothing but progress and appends two lines to $GITHUB_ENV:
#   GATE_JITSI_HOSTS  the host with its port, as gate-run.sh reads it
#   OLC_TLS_TEST_PIN  the SHA-256 of the test root it is signed by, for a test
#                     build of a client that carries its own roots (this
#                     machine's store trusts the root by itself). The server
#                     sends the root after its certificate: the pin trusts only
#                     what it is sent
#
# It needs sudo and Docker, so the jitsi leg runs on GitHub's machines alone
# (gate-resolve.sh). docs/dev/release-gate.md, "The jitsi leg's own server".
# The host is an sslip.io name of the runner's own private address, so every
# resolver answers it and the certificate has a name to match.
set -euo pipefail

RELEASE=stable-11653
SUM=cab80ad46219181854a904ee45d52d2ec9df41c8ad7a84990b9272a3df82837b
PORT=18443
work="${RUNNER_TEMP:-/tmp}/gate-jitsi"

compose() { (cd "${work}/kit" && docker compose "$@"); }

certificate() { # <host>
  local host="$1" d="${work}/tls"
  mkdir -p "$d"
  openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 2 \
    -subj "/CN=gate jitsi test root" -keyout "$d/ca.key" -out "$d/ca.crt" 2>/dev/null
  openssl req -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes \
    -subj "/CN=${host}" -keyout "$d/cert.key" -out "$d/cert.csr" 2>/dev/null
  openssl x509 -req -in "$d/cert.csr" -CA "$d/ca.crt" -CAkey "$d/ca.key" -CAcreateserial -days 2 \
    -extfile <(printf 'subjectAltName=DNS:%s\nextendedKeyUsage=serverAuth\n' "$host") -out "$d/cert.crt" 2>/dev/null
  sudo cp "$d/ca.crt" /usr/local/share/ca-certificates/gate-jitsi.crt
  sudo update-ca-certificates >/dev/null 2>&1
}

up() {
  local address host cfg="${work}/config" i
  address="$(ip -4 route get 1.1.1.1 | sed -n 's/.* src \([0-9.]*\).*/\1/p')"
  [ -n "$address" ] || { echo "no address of this machine" >&2; exit 1; }
  host="gate.${address//./-}.sslip.io"

  mkdir -p "${work}/kit"
  curl -fsSL --retry 5 --retry-all-errors -o "${work}/kit.tgz" "https://github.com/jitsi/docker-jitsi-meet/archive/refs/tags/${RELEASE}.tar.gz"
  echo "${SUM}  ${work}/kit.tgz" | sha256sum -c --quiet -
  tar xzf "${work}/kit.tgz" -C "${work}/kit" --strip-components=1
  mkdir -p "$cfg"/{web/keys,prosody/config,prosody/prosody-plugins-custom,jicofo,jvb,storage/web,storage/prosody,storage/transcripts,tmp/web-load-test}

  certificate "$host"
  cat "${work}/tls/cert.crt" "${work}/tls/ca.crt" >"$cfg/web/keys/cert.crt"
  cp "${work}/tls/cert.key" "$cfg/web/keys/cert.key"

  cd "${work}/kit"
  cp env.example .env
  bash ./gen-passwords.sh
  sed -i -e "s#^CONFIG=.*#CONFIG=${cfg}#" -e 's#^HTTP_PORT=.*#HTTP_PORT=127.0.0.1:18001#' -e "s#^HTTPS_PORT=.*#HTTPS_PORT=${PORT}#" .env
  cat >>.env <<ENV
PUBLIC_URL=https://${host}:${PORT}
JVB_ADVERTISE_IPS=${address}
JVB_PORT=10000
JICOFO_MAX_MEMORY=256m
VIDEOBRIDGE_MAX_MEMORY=512m
ENABLE_RECORDING=0
ENABLE_TRANSCRIPTIONS=0
ENABLE_IPV6=0
RESTART_POLICY=unless-stopped
ENV
  sudo chown -R 1000:1000 "$cfg" # the images run as this user
  for i in 1 2 3; do compose pull -q && break; sleep $((i * 10)); done
  compose up -d

  # Ready when the settings are served and the bridge has told Jicofo of itself.
  for i in $(seq 60); do
    if curl -fsS -m 3 "https://${host}:${PORT}/config.js" >/dev/null 2>&1 &&
      compose logs jicofo 2>/dev/null | grep -q "Added new videobridge"; then
      echo "the job's Jitsi is ready after $((i * 2)) s of waiting"
      {
        echo "GATE_JITSI_HOSTS=${host}:${PORT}"
        echo "OLC_TLS_TEST_PIN=$(openssl x509 -in "${work}/tls/ca.crt" -outform DER | sha256sum | cut -d' ' -f1)"
      } >>"${GITHUB_ENV:-/dev/stdout}"
      return 0
    fi
    sleep 2
  done
  echo "the job's Jitsi did not get ready" >&2
  compose ps >&2 || true
  compose logs --tail 40 >&2 || true
  exit 1
}

case "${1:-}" in
  up) up ;;
  logs) compose logs --no-color --tail "${2:-200}" ;;
  *) echo "usage: gate-jitsi.sh up | logs [lines]" >&2; exit 2 ;;
esac
