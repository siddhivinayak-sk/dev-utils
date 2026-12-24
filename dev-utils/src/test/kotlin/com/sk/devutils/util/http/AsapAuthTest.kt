package com.sk.devutils.util.http

import com.nimbusds.jose.crypto.RSASSAVerifier
import com.nimbusds.jwt.SignedJWT
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AsapAuthTest {
    @Test
    fun `issues a signed ASAP bearer with required claims and unique identifiers`() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val jwt = HttpAuth.JwtBearer(
            signAlgorithm = "RS256", issuer = "service", keyId = "service/key",
            audience = listOf("target"), expiresInSeconds = 120,
            key = KeyMaterial.PrivateOnly(SecretMaterial(pair.private.encoded, KeyFormat.DER))
        )
        val auth = HttpAuth.Asap(jwt)
        val received = AtomicReference<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            received.set(exchange.requestHeaders.getFirst("Authorization"))
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.start()
        try {
            val request = HttpRequestModel(url = "http://127.0.0.1:${server.address.port}/", auth = auth)
            val executor = HttpRequestExecutor(guard = PrivateAddressGuard { emptyList() })
            assertIs<HttpOutcome.Success>(executor.execute(request, hook = HttpSafetyHook.ALLOW))
            val first = SignedJWT.parse(received.get().removePrefix("Bearer "))
            assertTrue(first.verify(RSASSAVerifier(pair.public as RSAPublicKey)))
            assertEquals("service/key", first.header.keyID)
            assertEquals("service", first.jwtClaimsSet.issuer)
            assertEquals(listOf("target"), first.jwtClaimsSet.audience)
            assertNotNull(first.jwtClaimsSet.jwtid)
            assertEquals(120000, first.jwtClaimsSet.expirationTime.time - first.jwtClaimsSet.issueTime.time)
            assertIs<HttpOutcome.Success>(executor.execute(request, hook = HttpSafetyHook.ALLOW))
            val second = SignedJWT.parse(received.get().removePrefix("Bearer "))
            assertTrue(first.jwtClaimsSet.jwtid != second.jwtClaimsSet.jwtid)
            val restored = HttpModelJson.fromJson(HttpModelJson.toJson(request, true)).auth as HttpAuth.Asap
            assertEquals(jwt.copy(key = null), restored.jwt)
            val invalid = request.copy(auth = HttpAuth.Asap(jwt.copy(expiresInSeconds = 3601)))
            assertEquals(FailureStage.INVALID_REQUEST, assertIs<HttpOutcome.Failure>(
                executor.execute(invalid, hook = HttpSafetyHook.ALLOW)
            ).failure.stage)
        } finally {
            server.stop(0)
        }
    }
}
