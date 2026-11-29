package android.net

import android.os.Parcel

internal fun testUri(raw: String = "https://example.test/audio"): Uri = StubUri(raw)

private class StubUri(
    private val raw: String,
) : Uri() {
    override fun isHierarchical(): Boolean = true

    override fun isRelative(): Boolean = false

    override fun getScheme(): String = "https"

    override fun getSchemeSpecificPart(): String = raw.substringAfter(":", raw)

    override fun getEncodedSchemeSpecificPart(): String = schemeSpecificPart

    override fun getAuthority(): String = "example.test"

    override fun getEncodedAuthority(): String = authority

    override fun getUserInfo(): String? = null

    override fun getEncodedUserInfo(): String? = null

    override fun getHost(): String = "example.test"

    override fun getPort(): Int = -1

    override fun getPath(): String = "/audio"

    override fun getEncodedPath(): String = path

    override fun getQuery(): String? = null

    override fun getEncodedQuery(): String? = null

    override fun getFragment(): String? = null

    override fun getEncodedFragment(): String? = null

    override fun getPathSegments(): MutableList<String> = mutableListOf("audio")

    override fun getLastPathSegment(): String = "audio"

    override fun toString(): String = raw

    override fun buildUpon(): Builder = Builder()

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) = Unit
}
