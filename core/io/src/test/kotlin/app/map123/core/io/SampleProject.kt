package app.map123.core.io

import app.map123.core.model.AttributeType
import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.HeightSource
import app.map123.core.model.Layer
import app.map123.core.model.ProjectAttribute
import app.map123.core.model.ProjectAttributeType
import app.map123.core.model.SyncMeta
import app.map123.core.model.Vertex
import app.map123.core.storage.MEDIA_DIR
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.ProjectStore
import java.io.File

/**
 * A realistic project with everything export must handle: three layer types, attributes incl. a photo, an
 * averaged point, soft-deleted feature/vertex/layer, an incomplete polygon, and a track.
 * Live content: 3 points, 1 line (3 vertices), 2 polygons (1 incomplete), 1 track (4 vertices).
 */
internal class SampleProject(store: ProjectStore) {
    val db: ProjectDb = store.create("Contoh Ekspor")
    lateinit var patok: Layer
    lateinit var jalan: Layer
    lateinit var bidang: Layer

    private fun v(lat: Double, lon: Double, fix: FixQuality = FixQuality.RTK_FIX, epochs: Int? = null) = Vertex(
        meta = SyncMeta("", 0, 0, ""), featureUuid = "", seq = -1, lat = lat, lon = lon,
        ellipsoidHeight = 712.345, geoidSeparation = 25.1, orthoHeight = 687.245, heightSource = HeightSource.RECEIVER,
        speed = 0.0, bearing = null, time = 1_764_300_000_000L, startTime = epochs?.let { 1_764_299_990_000L },
        accuracyH = 0.012, accuracyV = 0.021, fixQuality = fix, antennaHeight = 1.8, satellites = 22, hdop = 0.6, pdop = 1.1,
        source = CoordinateSource.GNSS, frame = "WGS84", averagedEpochs = epochs,
    )

    init {
        patok = db.addLayer("Patok Batas", GeometryType.POINT, 0xFF4A1F5E.toInt())
        val kode = db.addField(patok.meta.uuid, "Kode Patok", AttributeType.TEXT)
        val tinggi = db.addField(patok.meta.uuid, "Tinggi", AttributeType.NUMERIC)
        val foto = db.addField(patok.meta.uuid, "Foto", AttributeType.PHOTO)
        val ket = db.addField(patok.meta.uuid, "Keterangan Panjang", AttributeType.TEXT)
        db.addField(patok.meta.uuid, "Keterangan Pendek", AttributeType.TEXT)
        File(db.file.parentFile, "$MEDIA_DIR/foto/p1.jpg").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(-1, -40, -1, -39)) }
        for (i in 1..3) {
            val f = db.newFeature(patok.meta.uuid, "P$i", if (i == 1) "dekat \"pagar\", sisi utara" else "")
            db.appendVertex(patok.meta.uuid, f.meta.uuid, v(-6.9147 - i * 1e-4, 107.6098 + i * 1e-4, epochs = if (i == 1) 30 else null))
            db.setAttribute(patok.meta.uuid, f.meta.uuid, kode.meta.uuid, "BPN-0$i")
            db.setAttribute(patok.meta.uuid, f.meta.uuid, tinggi.meta.uuid, "${700 + i},5")
            if (i == 1) {
                db.setAttribute(patok.meta.uuid, f.meta.uuid, foto.meta.uuid, "foto/p1.jpg")
                db.setAttribute(patok.meta.uuid, f.meta.uuid, ket.meta.uuid, "Batas desa Cibiru – Cileunyi")
            }
        }
        db.newFeature(patok.meta.uuid, "Dihapus").let { f ->
            db.appendVertex(patok.meta.uuid, f.meta.uuid, v(-6.0, 107.0))
            db.deleteFeature(patok.meta.uuid, f.meta.uuid)
        }

        jalan = db.addLayer("Jalan", GeometryType.LINE, 0xFFE5A50A.toInt())
        db.newFeature(jalan.meta.uuid, "Ruas 1").let { f ->
            val pts = listOf(-6.9147 to 107.6098, -6.9150 to 107.6102, -6.9199 to 107.6199, -6.9153 to 107.6100)
            pts.forEachIndexed { i, (la, lo) ->
                val stored = db.appendVertex(jalan.meta.uuid, f.meta.uuid, v(la, lo, if (i == 0) FixQuality.RTK_FLOAT else FixQuality.RTK_FIX))
                if (i == 2) db.deleteVertex(jalan.meta.uuid, f.meta.uuid, stored.meta.uuid)
            }
        }

        bidang = db.addLayer("Bidang Tanah", GeometryType.POLYGON, 0xFF2E7D32.toInt(), fillColor = 0x662E7D32)
        db.newFeature(bidang.meta.uuid, "Bidang 1").let { f ->
            // clockwise in lon/lat, so writers must reorient for GeoJSON/KML
            listOf(-6.9147 to 107.6098, -6.9147 to 107.6108, -6.9155 to 107.6108, -6.9155 to 107.6098)
                .forEach { (la, lo) -> db.appendVertex(bidang.meta.uuid, f.meta.uuid, v(la, lo)) }
        }
        db.newFeature(bidang.meta.uuid, "Belum lengkap").let { f -> db.appendVertex(bidang.meta.uuid, f.meta.uuid, v(-6.91, 107.61)) }

        db.addLayer("Layer Dihapus", GeometryType.POINT, 0).let { l ->
            db.newFeature(l.meta.uuid, "x").let { f -> db.appendVertex(l.meta.uuid, f.meta.uuid, v(-6.0, 107.0)) }
            db.deleteLayer(l.meta.uuid)
        }

        // A renamed and a deleted field: the GeoPackage column follows the new name, the other one is gone.
        val lebar = db.addField(jalan.meta.uuid, "Lebar", AttributeType.NUMERIC)
        val salah = db.addField(jalan.meta.uuid, "Salah", AttributeType.TEXT)
        db.features(jalan.meta.uuid).single().meta.uuid.let { f ->
            db.setAttribute(jalan.meta.uuid, f, lebar.meta.uuid, "4,5")
            db.setAttribute(jalan.meta.uuid, f, salah.meta.uuid, "tidak diekspor")
        }
        db.updateField(lebar.copy(name = "Lebar Jalan"))
        db.deleteField(jalan.meta.uuid, salah.meta.uuid)
        db.saveProjectAttributes(
            listOf(ProjectAttribute(SyncMeta("", 0, 0, ""), "Surveyor", "Tim A", ProjectAttributeType.TEXT, emptyList(), required = true, maxLength = 40)),
        )

        val t = db.startTrack("Track pagi", 0xFF1565C0.toInt())
        repeat(4) { i -> db.appendTrackVertex(t.meta.uuid, v(-6.914 - i * 1e-4, 107.609)) }
    }

    /** One live photo point with its file, one deleted. Not part of the default sample, whose counts tests rely on. */
    fun addPhotos() {
        File(db.file.parentFile, "$MEDIA_DIR/foto/titik1.jpg").writeBytes(byteArrayOf(-1, -40, -1, -39))
        db.addPhoto("foto/titik1.jpg", "ke arah utara", v(-6.9152, 107.6105))
        db.deletePhoto(db.addPhoto("foto/hapus.jpg", "", v(-6.9, 107.6)).meta.uuid)
    }
}
