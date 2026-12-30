package com.hereliesaz.geministrator.control

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ControlRedactionTest {
    private val filler = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

    @Test
    fun anUnterminatedPemBlockRedactsOnlyItsOwnBodyNotTheRestOfTheText() {
        val begin = "-----BEGIN " + "PRIVATE KEY-----"
        val text = """{"a":"$begin\nMIIEvQIBADANBgkqhkiG9w0BAQEFAASC","b":"keep-me-visible"}"""
        val out = ControlRedaction.scrub(text)
        assertFalse("MIIEvQIBADANBgkqhkiG9w0BAQEFAASC" in out, out)
        assertTrue("keep-me-visible" in out, "text after the key must survive: $out")
    }

    @Test
    fun aTerminatedPemBlockIsRemovedWhole() {
        val begin = "-----BEGIN RSA " + "PRIVATE KEY-----"
        val end = "-----END RSA " + "PRIVATE KEY-----"
        val out = ControlRedaction.scrub("before $begin\nQUJDREVGRw==\n$end after")
        assertEquals("before ${ControlRedaction.MASK} after", out)
    }

    @Test
    fun oneRedactorCoversTheShapesTheProviderErrorRedactorKnew() {
        val keys = listOf("x" + "ai-" + filler.take(24), "h" + "f_" + filler.take(24))
        keys.forEach { assertFalse(it in ControlRedaction.scrub("bad key $it"), it) }
        assertEquals("Authorization: Bearer ${ControlRedaction.MASK}", ControlRedaction.scrub("Authorization: Bearer abc123def456ghi789"))
        val fields = ControlRedaction.scrub("""{"password":"hunter22","x-api-key": "zzzz9999"}""")
        assertFalse("hunter22" in fields, fields)
        assertFalse("zzzz9999" in fields, fields)
        assertFalse("dXNlcjpwYXNz" in ControlRedaction.scrub("Authorization: Basic dXNlcjpwYXNz"))
    }

    @Test
    fun aTelegramTokenInsideAnApiAddressIsRemoved() {
        val secret = "123456789" + ":" + filler.take(35)
        val out = ControlRedaction.scrub("Request timeout [url=https://api.telegram.org/bot$secret/getUpdates]")
        assertFalse(filler.take(35) in out, out)
        assertTrue("api.telegram.org/bot" in out && "/getUpdates" in out, out)
    }

    @Test
    fun aPasswordInAnAddressIsRemovedAndTheHostStays() {
        val out = ControlRedaction.scrub("could not reach https://ann:" + "s3cretpass" + "@git.example.com/a/b.git today")
        assertEquals("could not reach https://${ControlRedaction.MASK}@git.example.com/a/b.git today", out)
        val kept = "ssh://git@example.com/a.git http://localhost:8080/x?at=a@b postgres://\${USER}:\${PASS}@db/app"
        assertEquals(kept, ControlRedaction.scrub(kept))
    }

    @Test
    fun ordinaryTextIsUnchanged() {
        val body = """{"error":{"message":"max_tokens: 4096 exceeds limit; reasoning is not supported for this model"}}"""
        assertEquals(body, ControlRedaction.scrub(body))
    }

    @Test
    fun codeThatOnlyNamesACredentialIsLeftAsItIs() {
        val code = listOf(
            "val token = request.header(name)", "val token = env(\"API_TOKEN\")", "this.token = token", "secret = os.environ[\"K\"]",
            "val password: String? = null", "apiKey = config.apiKey", "// uses Bearer authentication",
        ).joinToString("\n")
        assertEquals(code, ControlRedaction.scrub(code))
        assertFalse(ControlRedaction.containsKey(code))
    }

    @Test
    fun scrubbingADocumentKeepsItValidJson() {
        val document = buildJsonObject { put("text", "val token = env(\"API_TOKEN\") // token=abcd1234efgh"); put("password", "hunter22") }.toString()
        val out = Json.parseToJsonElement(ControlRedaction.scrubDocument(document)).jsonObject
        assertEquals("val token = env(\"API_TOKEN\") // token=${ControlRedaction.MASK}", out.getValue("text").jsonPrimitive.content)
        assertEquals(ControlRedaction.MASK, out.getValue("password").jsonPrimitive.content)
    }

    @Test
    fun aDataLineStaysADataLine() {
        val out = ControlRedaction.scrubDocument("data: {\"a\":\"token=abcd1234\"}\n\n")
        assertEquals("data: {\"a\":\"token=${ControlRedaction.MASK}\"}\n\n", out)
        assertEquals("data: [DONE]\n\n", ControlRedaction.scrubDocument("data: [DONE]\n\n"))
    }

    @Test
    fun aReferenceToAKeptSecretIsNotASecret() {
        val reference = "The key is {{secret:DEPLOY_KEY}}."
        assertEquals(reference, ControlRedaction.scrub(reference))
        assertEquals("secret:${ControlRedaction.MASK}", ControlRedaction.scrub("secret:hunter22"))
        assertEquals("{{secret:${ControlRedaction.MASK}", ControlRedaction.scrub("{{secret:hunter22"))
    }
}
