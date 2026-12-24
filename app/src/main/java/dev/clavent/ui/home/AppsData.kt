package dev.clavent.ui.home

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import dev.clavent.futures.Kind
import dev.clavent.futures.Position
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.CpIcons
import java.text.NumberFormat
import java.util.Locale

/** How an area card's live value is tinted: plain, winning (green) or losing (red). */
enum class AreaValueTone { NORMAL, POSITIVE, NEGATIVE }

/** The icon-chip hue of an area tile (the design colours each area's glyph). */
enum class AreaHue { VIOLET, GREEN, BLUE, AMBER, PINK }

/**
 * One tile of the ALANLAR grid: an app area with one live line, tapping opens that area.
 * [description] is the tile's one-line description, shown whenever no live [value] is known,
 * so a tile never renders an empty line.
 */
data class AreaEntry(
    val icon: ImageVector,
    val title: String,
    val value: String?,
    val tone: AreaValueTone,
    val dest: Destination,
    val hue: AreaHue,
    val description: String,
)

/** The line an area tile shows: the live value when there is one, otherwise its description. */
fun areaLine(area: AreaEntry): String = area.value?.takeIf { it.isNotBlank() } ?: area.description

/** One installed mini app as its store row shows it (manifest fields only; nothing is invented). */
data class MiniAppEntryUi(
    val id: String,
    /** The archived versions under files/apps/<id>/versions, newest first. */
    val versions: List<String>,
    val manifest: dev.clavent.tools.miniapp.MiniAppManifest,
) {
    val name: String get() = manifest.name
    val version: String get() = manifest.version
    val toolCount: Int get() = manifest.tools.size
    val hosts: List<String> get() = manifest.network?.hosts.orEmpty()

    /** The manifest's one-line description, trimmed; blank on legacy manifests (see [miniAppDescription]). */
    val description: String get() = manifest.description.trim()

    /** The manifest's icon glyph key, lowercased; blank on legacy manifests (see [miniAppIcon]). */
    val iconKey: String get() = manifest.icon.trim().lowercase()
}

/**
 * The line a mini-app row shows under its name: the manifest description when the app declared one,
 * otherwise the caller's real fallback (the tools line), so the row never shows an empty line.
 */
fun miniAppDescription(
    entry: MiniAppEntryUi,
    fallback: String,
): String = entry.description.ifBlank { fallback }

/** The fallback tile letter of a legacy mini app (no declared icon): its own name's first letter. */
fun miniAppTileInitial(entry: MiniAppEntryUi): String =
    entry.name.firstOrNull()?.uppercaseChar()?.toString() ?: "?"

/** Manifest icon keys and the app's own glyphs (mirrors MiniAppManifests.ICON_KEYS in :tools). */
private val miniAppIcons: Map<String, ImageVector> by lazy {
    mapOf(
        "wallet" to CpIcons.Wallet,
        "candles" to CpIcons.Candles,
        "chart" to CpIcons.Chart,
        "heart" to CpIcons.Heart,
        "ball" to CpIcons.Ball,
        "database" to CpIcons.Database,
        "droplet" to CpIcons.Droplet,
        "exchange" to CpIcons.Exchange,
        "list" to CpIcons.List,
        "notebook" to CpIcons.Notebook,
        "receipt" to CpIcons.Receipt,
        "clock" to CpIcons.Clock,
        "calendar" to CpIcons.Calendar,
        "bolt" to CpIcons.Bolt,
        "grid" to CpIcons.Grid,
        "globe" to CpIcons.Globe,
        "shield" to CpIcons.Shield,
        "bulb" to CpIcons.Bulb,
        "camera" to CpIcons.Camera,
        "image" to CpIcons.Image,
        "document" to CpIcons.Document,
        "chat" to CpIcons.Chat,
        "check" to CpIcons.Check,
        "sparkles" to CpIcons.Sparkles,
        "layers" to CpIcons.Layers,
        "pin" to CpIcons.Pin,
        "bell" to CpIcons.Bell,
        "moon" to CpIcons.Moon,
        "person" to CpIcons.Person,
        "folder" to CpIcons.Folder,
    )
}

/** The app's own glyph for a manifest icon key; null for blank/unknown keys (legacy apps keep their letter tile). */
fun miniAppIcon(iconKey: String): ImageVector? = miniAppIcons[iconKey.trim().lowercase()]

/** The network pill of a mini-app row: no hosts, or the count with the first host (the design's wording). */
fun miniAppNetworkLine(
    hosts: List<String>,
    noneLine: String,
    hostsLine: (count: Int, firstHost: String) -> String,
): String = if (hosts.isEmpty()) noneLine else hostsLine(hosts.size, hosts.first())

/** Case-insensitive name/id filter of the apps search; a blank query keeps everything. */
fun filterMiniApps(
    entries: List<MiniAppEntryUi>,
    query: String,
    locale: Locale,
): List<MiniAppEntryUi> {
    val q = query.trim().lowercase(locale)
    if (q.isEmpty()) return entries
    return entries.filter { it.name.lowercase(locale).contains(q) || it.id.lowercase(locale).contains(q) }
}

/**
 * The futures area line: the summed unrealized P&L of the open real positions in USDT, like the design's
 * "▲ +12,40 USDT". Null when no open real position carries a value (the caller falls back to the count).
 */
fun futuresPnlLine(
    positions: List<Position>,
    locale: Locale,
    upLine: (String) -> String,
    downLine: (String) -> String,
): Pair<String, AreaValueTone>? {
    val open =
        positions.filter { it.kind == Kind.REAL && it.closedAt == null && !it.unfilled }
    val valued = open.mapNotNull { it.unrealizedPnl }
    if (valued.isEmpty()) return null
    val sum = valued.sum()
    val fmt =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
    return if (sum >= 0) {
        upLine(fmt.format(sum)) to AreaValueTone.POSITIVE
    } else {
        downLine(fmt.format(sum)) to AreaValueTone.NEGATIVE
    }
}

/**
 * Mini-app tile gradients (the design's varied tiles): the tile background is picked deterministically
 * from the app id; the glyph on it is the manifest icon ([miniAppIcon]) or, for legacy apps without
 * one, the app name's first letter. The ARGB values live in consts so the palette reads as six named pairs.
 */
private const val TILE_VIOLET_FROM: Long = 0xFF8B5CF6
private const val TILE_VIOLET_TO: Long = 0xFF6D28D9
private const val TILE_SKY_FROM: Long = 0xFF0EA5E9
private const val TILE_SKY_TO: Long = 0xFF2563EB
private const val TILE_TEAL_FROM: Long = 0xFF2DD4BF
private const val TILE_TEAL_TO: Long = 0xFF0D9488
private const val TILE_AMBER_FROM: Long = 0xFFD97706
private const val TILE_AMBER_TO: Long = 0xFFB45309
private const val TILE_PINK_FROM: Long = 0xFFEC4899
private const val TILE_PINK_TO: Long = 0xFFBE185D
private const val TILE_INDIGO_FROM: Long = 0xFF818CF8
private const val TILE_INDIGO_TO: Long = 0xFF4F46E5

val MiniAppTileGradients: List<Pair<Color, Color>> =
    listOf(
        Color(TILE_VIOLET_FROM) to Color(TILE_VIOLET_TO),
        Color(TILE_SKY_FROM) to Color(TILE_SKY_TO),
        Color(TILE_TEAL_FROM) to Color(TILE_TEAL_TO),
        Color(TILE_AMBER_FROM) to Color(TILE_AMBER_TO),
        Color(TILE_PINK_FROM) to Color(TILE_PINK_TO),
        Color(TILE_INDIGO_FROM) to Color(TILE_INDIGO_TO),
    )

/** The apps screen's callbacks, bundled so the content stays testable with fixed rows. */
data class AppsActions(
    val onBack: () -> Unit,
    val onNavigate: (Destination) -> Unit,
    val onNewMiniApp: () -> Unit,
    val onAsk: (String) -> Unit,
)

fun miniAppTileBrush(id: String): Brush {
    val (from, to) = MiniAppTileGradients[(id.hashCode() and Int.MAX_VALUE) % MiniAppTileGradients.size]
    return Brush.linearGradient(listOf(from, to))
}
