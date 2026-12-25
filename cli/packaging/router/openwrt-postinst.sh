#!/bin/sh
# The package's post-install script (opkg: postinst; apk: post-install and
# post-upgrade). On the router, enable the service and (re)start it; while an
# image is being built (IPKG_INSTROOT set) the router is not running: do nothing.
if [ -z "${IPKG_INSTROOT:-}" ]; then
	/etc/init.d/ghostlane enable >/dev/null 2>&1 || true
	/etc/init.d/ghostlane restart >/dev/null 2>&1 || true
	echo "Ghostlane: type  ghostlane  for a menu that asks for your provider's link and connects"
	echo "Ghostlane: or  ghostlane add -  (it asks for the link)  and then  ghostlane connect"
	echo "Ghostlane: the proxy is on 127.0.0.1:1080 (settings: /etc/ghostlane/ghostlane.conf)"
fi
exit 0
