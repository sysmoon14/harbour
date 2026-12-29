package android.util

import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser

/** The same reader Android has: its own grew out of this one. */
object Xml {
    fun newPullParser(): XmlPullParser = KXmlParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true) }
}
