package org.olcbox.app.ui.features.home

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Whether a seller's block under its list may carry its button, the one that
 * opens the seller's link in the browser.
 *
 * True everywhere but in the build Google Play distributes (the `play` flavor,
 * `store_seller_buttons`): Play's payments policy does not let an app it
 * distributes lead its user to a payment outside the store, and a seller's
 * button most often leads to the page where its list is paid for. That build
 * draws the block's words and no button; the build on the releases page and the
 * desktop apps draw both. The iPhone has no button of a seller's either, nor its
 * words: there the block is the app's own expiry line alone ([providerTextShown]).
 */
internal val LocalSellerButtons = staticCompositionLocalOf { true }
