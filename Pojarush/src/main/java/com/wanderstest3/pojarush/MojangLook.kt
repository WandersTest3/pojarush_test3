package com.wanderstest3.pojarush

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/** The skin, the arms and the capes of a Microsoft account, changed where the official launcher changes them. */
object MojangLook {
    private const val API = "https://api.minecraftservices.com/minecraft/profile"
    private val JSON = "application/json".toMediaType()

    class Cape(val id: String, val name: String, val url: String, val active: Boolean)

    private fun call(profile: Profile, path: String, method: String, body: RequestBody? = null): JSONObject {
        val now = MicrosoftAuth.refresh(profile)
        if (now !== profile) Accounts.update(now)
        val request = Request.Builder().url(API + path).header("Authorization", "Bearer ${now.accessToken}").header("Accept", "application/json").method(method, body).build()
        Http.client.newCall(request).execute().use { r ->
            val text = r.body.string()
            val json = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
            if (r.isSuccessful) return json
            throw IOException(json.optString("errorMessage").ifBlank { "Minecraft: HTTP ${r.code}" })
        }
    }

    fun skin(profile: Profile, png: ByteArray, slim: Boolean) {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("variant", if (slim) "slim" else "classic")
            .addFormDataPart("file", "skin.png", png.toRequestBody("image/png".toMediaType())).build()
        call(profile, "/skins", "POST", body)
    }

    /** The same skin with the other arms. */
    fun arms(profile: Profile, slim: Boolean) {
        val skins = call(profile, "", "GET").optJSONArray("skins")
        val worn = (0 until (skins?.length() ?: 0)).map { skins!!.getJSONObject(it) }.firstOrNull { it.optString("state") == "ACTIVE" } ?: throw IOException("Minecraft: no skin")
        val body = JSONObject().put("variant", if (slim) "slim" else "classic").put("url", worn.getString("url"))
        call(profile, "/skins", "POST", body.toString().toRequestBody(JSON))
    }

    /** The capes the account has. */
    fun capes(profile: Profile): List<Cape> {
        val capes = call(profile, "", "GET").optJSONArray("capes") ?: return emptyList()
        return (0 until capes.length()).map { capes.getJSONObject(it) }.map {
            Cape(it.getString("id"), it.optString("alias"), it.getString("url").replace("http://", "https://"), it.optString("state") == "ACTIVE")
        }
    }

    /** Puts a cape on, or with none takes off the one that is on. */
    fun cape(profile: Profile, id: String?) {
        if (id == null) call(profile, "/capes/active", "DELETE")
        else call(profile, "/capes/active", "PUT", JSONObject().put("capeId", id).toString().toRequestBody(JSON))
    }
}
