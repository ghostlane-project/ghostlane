# ghcr.io/ghostlane-project/ghostlane-cli — the static program, the core's
# engine and the tun's hev on distroless.
# Build context: cli/ after `packaging/docker/stage.sh dist <version>` (or
# `make docker-stage`), which puts the released binaries under dist/docker/.
#
#   proxy: docker run -d --name ghostlane -p 127.0.0.1:1080:1080 \
#            -e GHOSTLANE_PROXY_LISTEN=0.0.0.0 -e GHOSTLANE_PROXY_USER=u -e GHOSTLANE_PROXY_PASS=p \
#            -e GHOSTLANE_SUBSCRIPTION='https://…' \
#            -v ghostlane:/data ghcr.io/ghostlane-project/ghostlane-cli \
#            run --connect DE --mode proxy
#   tun:   add --cap-add NET_ADMIN --device /dev/net/tun and --mode tun
#   then:  docker exec ghostlane ghostlane status
FROM gcr.io/distroless/static-debian12:latest
ARG TARGETPLATFORM
COPY dist/docker/${TARGETPLATFORM}/ghostlane /usr/bin/ghostlane
COPY dist/docker/${TARGETPLATFORM}/ghostlane-engine /usr/bin/ghostlane-engine
# hev, and the external module's program when the stage holds one (the bracket
# matches that file and nothing else; a source that matches nothing is no error
# while another source of the same COPY matches)
COPY dist/docker/${TARGETPLATFORM}/ghostlane-hev dist/docker/${TARGETPLATFORM}/ghostlane-ex[t] /usr/bin/
# the state (config, caches, device id) lives on the volume, whatever the
# command line says
ENV GHOSTLANE_STATE_DIR=/data
VOLUME /data
WORKDIR /data
ENTRYPOINT ["/usr/bin/ghostlane"]
CMD ["run"]
