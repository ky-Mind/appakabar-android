package org.appakabar.widgetsandbox.demo

import org.appakabar.widgetsandbox.RendererFactory
import org.appakabar.widgetsandbox.blitz.BlitzRenderer
import org.appakabar.widgetsandbox.litehtml.LitehtmlRenderer

/** The frozen native renderer prototypes, built in with -Ptw.nativeRenderers=true (src/noNativeRenderers: the build without them). */
object NativeRenderers {
    val blitz: RendererFactory? = BlitzRenderer.factory
    val blitzCanvas: RendererFactory? = BlitzRenderer.canvasFactory
    val litehtml: RendererFactory? = LitehtmlRenderer.factory
}
