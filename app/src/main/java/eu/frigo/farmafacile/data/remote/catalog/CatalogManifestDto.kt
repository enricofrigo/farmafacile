package eu.frigo.farmafacile.data.remote.catalog

import com.google.gson.annotations.SerializedName

data class CatalogManifestDto(
    @SerializedName("manifestVersion") val manifestVersion: Int = 0,
    @SerializedName("version") val version: String = "",
    @SerializedName("tag") val tag: String = "",
    @SerializedName("generatedAt") val generatedAt: String = "",
    @SerializedName("aifa") val aifa: CatalogArtifactDto? = null,
    @SerializedName("rdm") val rdm: CatalogArtifactDto? = null
)

data class CatalogArtifactDto(
    @SerializedName("version") val version: String = "",
    @SerializedName("schemaVersion") val schemaVersion: Int = 0,
    @SerializedName("filename") val filename: String = "",
    @SerializedName("url") val url: String = "",
    @SerializedName("sha256") val sha256: String = "",
    @SerializedName("compressedBytes") val compressedBytes: Long = 0L,
    @SerializedName("uncompressedBytes") val uncompressedBytes: Long = 0L,
    @SerializedName("recordCount") val recordCount: Int = 0,
    @SerializedName("drugCount") val drugCount: Int? = null,
    @SerializedName("manufacturerCount") val manufacturerCount: Int? = null,
    @SerializedName("cndCount") val cndCount: Int? = null,
    @SerializedName("sourceUrl") val sourceUrl: String? = null,
    @SerializedName("sourceLicense") val sourceLicense: String? = null
)
