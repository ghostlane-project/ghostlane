package org.olcbox.app.data.device

import platform.Foundation.NSLocale
import platform.Foundation.countryCode
import platform.Foundation.currentLocale

internal actual fun platformRoutingRegion(): String? = NSLocale.currentLocale.countryCode
