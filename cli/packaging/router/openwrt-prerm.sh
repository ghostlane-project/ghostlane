#!/bin/sh
# The package's pre-remove script (opkg: prerm; apk: pre-deinstall): stop the
# service and take it out of the boot order. Not while an image is built.
if [ -z "${IPKG_INSTROOT:-}" ]; then
	/etc/init.d/ghostlane stop >/dev/null 2>&1 || true
	/etc/init.d/ghostlane disable >/dev/null 2>&1 || true
fi
exit 0
