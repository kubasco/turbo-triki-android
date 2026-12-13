package pl.turbotriki.game

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Low-poly sportowy sedan obracajacy sie w 3D (intro):
 * przekroje nadwozia + kabina + detale + kola, plaskie cieniowanie, sortowanie scian
 * od najdalszej i odrzucanie tylnych scian. Kamera patrzy lekko z gory.
 */
class CarModel3D {
    private class V3(val x: Float, val y: Float, val z: Float)
    private class Face(val v: IntArray, val color: Int)

    private val verts = ArrayList<V3>()
    private val faces = ArrayList<Face>()
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // FILL_AND_STROKE domyka szczeliny miedzy sasiednimi scianami po antyaliasingu
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = 1.2f
        strokeJoin = Paint.Join.ROUND
    }

    init { build() }

    private fun v(x: Float, y: Float, z: Float): Int { verts += V3(x, y, z); return verts.size - 1 }
    private fun f(color: Int, vararg idx: Int) { faces += Face(idx, color) }
    private fun quad(a: V3, b: V3, c: V3, d: V3, color: Int) =
        f(color, v(a.x, a.y, a.z), v(b.x, b.y, b.z), v(c.x, c.y, c.z), v(d.x, d.y, d.z))

    private fun build() {
        val body = rgb(200, 16, 24); val glass = rgb(24, 28, 50); val tire = rgb(24, 24, 28)
        val rim = rgb(104, 104, 110); val rimIn = rgb(48, 48, 52); val trim = rgb(34, 36, 40)

        // z, polowa szerokosci (linia ramion), dol, linia ramion, gora; przod = -z
        val sec = arrayOf(
            floatArrayOf(-1.10f, .70f, .13f, .24f, .29f), floatArrayOf(-1.00f, .80f, .10f, .27f, .34f),
            floatArrayOf(-.85f, .86f, .09f, .30f, .38f), floatArrayOf(-.68f, .91f, .09f, .32f, .41f),
            floatArrayOf(-.45f, .88f, .09f, .33f, .44f), floatArrayOf(-.20f, .88f, .09f, .34f, .45f),
            floatArrayOf(.10f, .88f, .09f, .35f, .46f), floatArrayOf(.40f, .89f, .09f, .36f, .47f),
            floatArrayOf(.66f, .92f, .10f, .37f, .48f), floatArrayOf(.88f, .88f, .11f, .37f, .48f),
            floatArrayOf(1.06f, .80f, .15f, .36f, .44f))
        val b0 = verts.size
        for (s in sec) {
            val (z, hw, yb, ysh, yt) = s
            v(-hw * .95f, yb, z); v(hw * .95f, yb, z); v(hw, ysh, z)
            v(hw * .80f, yt, z); v(-hw * .80f, yt, z); v(-hw, ysh, z)
        }
        for (i in 0 until sec.size - 1) {
            val a = b0 + 6 * i; val b = a + 6
            f(body, a + 1, b + 1, b + 2, a + 2); f(body, a + 2, b + 2, b + 3, a + 3)
            f(body, a + 4, a + 3, b + 3, b + 4); f(body, a + 5, a + 4, b + 4, b + 5)
            f(body, a, a + 5, b + 5, b)
        }
        f(body, b0, b0 + 1, b0 + 2, b0 + 3, b0 + 4, b0 + 5)
        val bl = b0 + 6 * (sec.size - 1)
        f(body, bl, bl + 5, bl + 4, bl + 3, bl + 2, bl + 1)

        // kabina: szyba przednia, dach, dach, szyba tylna; boki: 3 szyby + slupek C
        val cab = arrayOf(floatArrayOf(-.45f, .78f, .44f, .45f), floatArrayOf(-.10f, .70f, .46f, .80f),
            floatArrayOf(.18f, .67f, .47f, .83f), floatArrayOf(.44f, .64f, .47f, .79f), floatArrayOf(.82f, .74f, .48f, .49f))
        val topGlass = booleanArrayOf(true, false, false, true)
        val sideGlass = booleanArrayOf(true, true, true, false)
        val c0 = verts.size
        for (s in cab) {
            val (z, hw, yb, yt) = s
            v(-hw, yb, z); v(hw, yb, z); v(hw * .80f, yt, z); v(-hw * .80f, yt, z)
        }
        for (i in 0 until cab.size - 1) {
            val a = c0 + 4 * i; val b = a + 4
            f(if (topGlass[i]) glass else body, a + 3, a + 2, b + 2, b + 3)
            f(if (sideGlass[i]) glass else body, a + 1, b + 1, b + 2, a + 2)
            f(if (sideGlass[i]) glass else body, a, a + 3, b + 3, b)
        }

        val light = rgb(220, 248, 255)
        for (sg in intArrayOf(-1, 1)) {
            val s = sg.toFloat()
            quad(V3(s * .30f, .23f, -1.106f), V3(s * .62f, .25f, -1.106f), V3(s * .66f, .28f, -1.106f), V3(s * .36f, .27f, -1.106f), light)
            quad(V3(s * .735f, .245f, -1.08f), V3(s * .83f, .27f, -.99f), V3(s * .83f, .31f, -.99f), V3(s * .735f, .28f, -1.08f), light)
            quad(V3(s * .48f, .14f, -1.106f), V3(s * .66f, .14f, -1.106f), V3(s * .64f, .20f, -1.106f), V3(s * .48f, .20f, -1.106f), trim)
            quad(V3(s * .40f, .33f, 1.066f), V3(s * .74f, .33f, 1.066f), V3(s * .74f, .38f, 1.066f), V3(s * .40f, .38f, 1.066f), Color.RED)
            quad(V3(s * .876f, .09f, -.62f), V3(s * .876f, .09f, .58f), V3(s * .878f, .125f, .58f), V3(s * .878f, .125f, -.62f), trim)
            quad(V3(s * .879f, .125f, -.55f), V3(s * .879f, .125f, .55f), V3(s * .880f, .14f, .55f), V3(s * .880f, .14f, -.55f), rgb(196, 196, 196))
            quad(V3(s * .80f, .47f, -.40f), V3(s * .96f, .48f, -.36f), V3(s * .96f, .53f, -.36f), V3(s * .80f, .53f, -.40f), body)
        }
        quad(V3(-.26f, .13f, -1.106f), V3(.26f, .13f, -1.106f), V3(.26f, .21f, -1.106f), V3(-.26f, .21f, -1.106f), trim)

        // kola: opona, felga, ciemny srodek
        val radius = floatArrayOf(.23f, .16f, .07f); val off = floatArrayOf(.915f, .925f, .93f)
        val cols = intArrayOf(tire, rim, rimIn)
        for (sx in intArrayOf(-1, 1)) for (zc in floatArrayOf(-.70f, .66f)) for (l in 0 until 3) {
            val idx = IntArray(12) { i ->
                val a = i * PI.toFloat() / 6 + if (l > 0) PI.toFloat() / 12 else 0f
                v(sx * off[l], .20f + sin(a) * radius[l], zc + cos(a) * radius[l])
            }
            f(cols[l], *idx)
        }
    }

    // bufory na transformacje - bez alokacji w kazdej klatce
    private val tx = FloatArray(512); private val ty = FloatArray(512); private val tz = FloatArray(512)
    private val visIdx = IntArray(256); private val visDepth = FloatArray(256); private val visCol = IntArray(256)

    /** Rysuje auto: (cx, cy) srodek na ekranie, focal = skala perspektywy w px, angle = obrot. */
    fun draw(c: Canvas, cx: Float, cy: Float, focal: Float, angle: Float) {
        val d = 4.2f; val elev = -0.42f   // elev < 0 = kamera z gory
        val ca = cos(angle); val sa = sin(angle); val ce = cos(elev); val se = sin(elev)
        fun xf(x: Float, y0: Float, z0: Float, out: Int, ox: FloatArray, oy: FloatArray, oz: FloatArray) {
            val xr = x * ca + z0 * sa; val zr = -x * sa + z0 * ca; val y = y0 - 0.3f
            ox[out] = xr; oy[out] = y * ce - zr * se; oz[out] = y * se + zr * ce
        }
        fun px(i: Int) = cx + tx[i] * focal / (tz[i] + d)
        fun py(i: Int) = cy - ty[i] * focal / (tz[i] + d)

        // cien na ziemi: rzut prostokata podwozia
        val sh = floatArrayOf(-.95f, -1.15f, .95f, -1.15f, .95f, 1.10f, -.95f, 1.10f)
        val base = verts.size
        for (i in 0 until 4) xf(sh[2 * i], 0f, sh[2 * i + 1], base + i, tx, ty, tz)
        path.reset()
        path.moveTo(px(base), py(base))
        for (i in 1 until 4) path.lineTo(px(base + i), py(base + i))
        path.close()
        paint.color = Color.argb(150, 0, 0, 0)
        c.drawPath(path, paint)

        for (i in verts.indices) xf(verts[i].x, verts[i].y, verts[i].z, i, tx, ty, tz)
        val o = verts.size + 4
        xf(0f, .33f, 0f, o, tx, ty, tz)   // srodek auta - normalne zawsze na zewnatrz

        val lx = -0.35f; val ly = 0.78f; val lz = -0.52f
        var nv = 0
        for ((fi, face) in faces.withIndex()) {
            val a = face.v[0]; val b = face.v[1]; val cc = face.v[2]
            var nx = (ty[b] - ty[a]) * (tz[cc] - tz[a]) - (tz[b] - tz[a]) * (ty[cc] - ty[a])
            var ny = (tz[b] - tz[a]) * (tx[cc] - tx[a]) - (tx[b] - tx[a]) * (tz[cc] - tz[a])
            var nz = (tx[b] - tx[a]) * (ty[cc] - ty[a]) - (ty[b] - ty[a]) * (tx[cc] - tx[a])
            var mx = 0f; var my = 0f; var mz = 0f
            for (k in face.v) { mx += tx[k]; my += ty[k]; mz += tz[k] }
            mx /= face.v.size; my /= face.v.size; mz /= face.v.size
            if (nx * (mx - tx[o]) + ny * (my - ty[o]) + nz * (mz - tz[o]) < 0) { nx = -nx; ny = -ny; nz = -nz }
            if (nx * mx + ny * my + nz * (mz + d) >= 0) continue   // tylem do kamery
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len < 1e-6f) continue
            val lit = (nx * lx + ny * ly + nz * lz) / len
            visIdx[nv] = fi; visDepth[nv] = mz; visCol[nv] = shade(face.color, 0.35f + 0.85f * max(0f, lit)); nv++
        }
        for (i in 1 until nv) {   // od najdalszej
            var j = i
            while (j > 0 && visDepth[j] > visDepth[j - 1]) {
                visDepth[j] = visDepth[j - 1].also { visDepth[j - 1] = visDepth[j] }
                visIdx[j] = visIdx[j - 1].also { visIdx[j - 1] = visIdx[j] }
                visCol[j] = visCol[j - 1].also { visCol[j - 1] = visCol[j] }
                j--
            }
        }
        for (i in 0 until nv) {
            val face = faces[visIdx[i]]
            path.reset()
            path.moveTo(px(face.v[0]), py(face.v[0]))
            for (k in 1 until face.v.size) path.lineTo(px(face.v[k]), py(face.v[k]))
            path.close()
            paint.color = visCol[i]
            c.drawPath(path, paint)
        }
    }

    private fun shade(c: Int, k: Float): Int =
        Color.rgb(min(255, (Color.red(c) * k).toInt()), min(255, (Color.green(c) * k).toInt()), min(255, (Color.blue(c) * k).toInt()))

    private fun rgb(r: Int, g: Int, b: Int) = Color.rgb(r, g, b)
}
