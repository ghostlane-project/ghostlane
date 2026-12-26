package org.olcbox.app.net

import android.content.Context
import org.olcbox.app.vpn.service.engine.hasPrivateDnsProvider

/**
 * [RequestNames] on a phone: not past a DNS provider its owner chose, whose
 * names are for that one alone, over TLS. Until the app has said which phone
 * this is ([install]) the system alone is asked, for the same reason.
 */
object AndroidRequestNames {
    @Volatile
    private var others: () -> List<String> = { emptyList() }

    internal val names = RequestNames(others = { others() })

    /** Called once, before anything asks for a host. */
    fun install(context: Context) {
        val app = context.applicationContext
        others = { if (hasPrivateDnsProvider(app, null)) emptyList() else RoutingDefaults.PUBLIC_DNS }
    }
}
