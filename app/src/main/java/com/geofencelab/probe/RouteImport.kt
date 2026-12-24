package com.geofencelab.probe

import android.util.Xml
import java.io.InputStream
import org.xmlpull.v1.XmlPullParser

private const val MAX_ROUTE_BYTES = 1_048_576
private val unsafeXml = Regex("<!\\s*(DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE)

internal fun importRoute(input: InputStream): List<RouteWaypoint> {
    val bytes = ByteArray(MAX_ROUTE_BYTES + 1)
    var length = 0
    while (length < bytes.size) {
        val count = input.read(bytes, length, bytes.size - length)
        if (count < 0) break
        length += count
    }
    require(length <= MAX_ROUTE_BYTES) { "Choose a route file no larger than 1 MiB." }
    val xml = bytes.decodeToString(endIndex = length, throwOnInvalidSequence = true).removePrefix("\uFEFF")
    require(!unsafeXml.containsMatchIn(xml)) { "XML document types and entities are disabled." }
    val parser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        setInput(xml.reader())
    }
    require(parser.nextTag() == XmlPullParser.START_TAG) { "Choose a GPX or KML route." }
    val root = parser.name
    require(root == "gpx" || root == "kml") { "Choose a GPX or KML route." }
    val points = mutableListOf<RouteWaypoint>()
    var routeCount = 0
    var routeDepth = -1
    val path = mutableListOf(root)

    fun add(lat: String?, lon: String?) {
        require(points.size < MAX_ROUTE_POINTS) { "Routes are limited to $MAX_ROUTE_POINTS waypoints." }
        val point = MockCoordinates.parse(lat.orEmpty(), lon.orEmpty())
        requireNotNull(point) { "The route contains invalid coordinates." }
        points += RouteWaypoint(point)
    }

    while (true) {
        when (parser.next()) {
            XmlPullParser.END_DOCUMENT -> break
            XmlPullParser.START_TAG -> {
                val parent = path.lastOrNull()
                val name = parser.name
                val route = if (root == "gpx") {
                    (name == "trkseg" && parent == "trk") || (name == "rte" && parent == "gpx")
                } else name == "LineString"
                if (route) {
                    require(++routeCount == 1) { "Import one connected route or track segment at a time." }
                    routeDepth = parser.depth
                }
                if (root == "gpx" && parser.depth == routeDepth + 1 &&
                    ((name == "trkpt" && parent == "trkseg") || (name == "rtept" && parent == "rte"))
                ) {
                    add(parser.getAttributeValue(null, "lat"), parser.getAttributeValue(null, "lon"))
                }
                if (root == "kml" && name == "coordinates" && parent == "LineString" && parser.depth == routeDepth + 1) {
                    require(points.isEmpty()) { "The line contains multiple coordinate lists." }
                    val coordinates = parser.nextText().trim()
                    Regex("\\S+").findAll(coordinates).forEach { match ->
                        val values = match.value.split(',')
                        require(values.size in 2..3) { "The KML line contains an invalid coordinate tuple." }
                        add(values[1], values[0])
                    }
                } else {
                    path.add(name)
                }
            }
            XmlPullParser.END_TAG -> {
                if (parser.depth == routeDepth) routeDepth = -1
                path.removeAt(path.lastIndex)
            }
        }
    }
    require(points.size >= 2) { "The file must contain at least two route points." }
    return points
}
