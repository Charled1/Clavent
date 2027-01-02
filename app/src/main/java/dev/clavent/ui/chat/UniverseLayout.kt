package dev.clavent.ui.chat

import dev.clavent.brain.Motion

/**
 * Where the apps stand around Clavent, worked out in Blood (hareket.blood): a seeded golden-angle start, then relaxation
 * until no two are closer than the minimum and none stands in the middle, which belongs to the face and the areas.
 * In dp; the same size and count always give the same picture.
 */
object UniverseLayout {
    data class Point(val x: Float, val y: Float)

    data class Dust(val x: Float, val y: Float, val r: Float, val phase: Float)

    data class Result(
        val points: List<Point>,
        val norms: List<Float>,
        val minPairDp: Float,
    )

    private const val DUST_COUNT = 32
    private const val NAME_HALF_HEIGHT_DP = 10f
    private const val APP_HALF_DP = 24f
    private const val AREA_HALF_DP = 20f
    private const val AREA_WORD_DP = 29f

    fun compute(
        widthDp: Float,
        heightDp: Float,
        count: Int,
        /** The areas around the face, as offsets from the middle: the middle is wider and each keeps room for its name. */
        areas: List<Point> = emptyList(),
    ): Result {
        val out = DoubleArray(count * 3 + 1)
        val asked = doubleArrayOf(widthDp.toDouble(), heightDp.toDouble(), count.toDouble()) + areas.flatMap { listOf(it.x.toDouble(), it.y.toDouble()) }
        if (!Motion.draw(Motion.Picture.APPS, asked, out)) return Result(List(count) { Point(widthDp / 2, heightDp / 2) }, List(count) { 0f }, 0f)
        return Result(List(count) { Point(out[it * 3].toFloat(), out[it * 3 + 1].toFloat()) }, List(count) { out[it * 3 + 2].toFloat() }, out[count * 3].toFloat())
    }

    /** Something a name may cover: its middle and half its width and height. */
    data class Block(val x: Float, val y: Float, val halfWidth: Float, val halfHeight: Float)

    fun appBlock(at: Point) = Block(at.x, at.y, APP_HALF_DP, APP_HALF_DP)

    /** An area is its round picture and the word under it. */
    fun areaBlocks(at: Point) = listOf(Block(at.x, at.y, AREA_HALF_DP, AREA_HALF_DP), Block(at.x, at.y + AREA_WORD_DP, AREA_HALF_DP, NAME_HALF_HEIGHT_DP))

    /** Whether a name of [letters] letters covers less over the app [at] a place than under it. */
    fun nameOver(
        at: Point,
        letters: Int,
        others: List<Block>,
        widthDp: Float,
        heightDp: Float,
    ): Boolean {
        val asked = (listOf(at.x, at.y, letters.toFloat(), widthDp, heightDp) + others.flatMap { listOf(it.x, it.y, it.halfWidth, it.halfHeight) }).map(Float::toDouble)
        val out = DoubleArray(1)
        return Motion.draw(Motion.Picture.NAME_OVER, asked.toDoubleArray(), out) && out[0] == 1.0
    }

    /** The areas on their ring of [radius], as offsets from the middle; the bottom stays free for the word under the face. */
    fun ring(
        count: Int,
        radius: Float,
    ): List<Point> {
        val out = DoubleArray(count * 2)
        Motion.draw(Motion.Picture.RING, doubleArrayOf(count.toDouble(), radius.toDouble()), out)
        return List(count) { Point(out[it * 2].toFloat(), out[it * 2 + 1].toFloat()) }
    }

    /** The 32 fixed dust motes, positions as fractions of the map size. */
    fun dust(): List<Dust> {
        val out = DoubleArray(DUST_COUNT * 4)
        if (!Motion.draw(Motion.Picture.DUST, doubleArrayOf(0.0), out)) return emptyList()
        return List(DUST_COUNT) { i -> Dust(out[i * 4].toFloat(), out[i * 4 + 1].toFloat(), out[i * 4 + 2].toFloat(), out[i * 4 + 3].toFloat()) }
    }
}
