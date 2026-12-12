package com.sk.devutils.util.inspect

import com.sk.cryptoutils.crypto.spi.CancellationToken
import com.sk.cryptoutils.crypto.spi.ProgressSink
import com.sk.cryptoutils.crypto.key.KeyLoadHints
import com.sk.cryptoutils.crypto.key.KeyLoader
import com.sk.cryptoutils.crypto.key.KeySource
import com.sk.cryptoutils.crypto.key.KeyEncryption
import com.sk.cryptoutils.crypto.key.KeyExportRequest
import com.sk.cryptoutils.crypto.key.KeyScope
import com.sk.cryptoutils.crypto.key.KeyWriter
import com.sk.cryptoutils.crypto.spi.KeyFormat
import com.sk.cryptoutils.crypto.spi.KeyMaterial
import com.sk.cryptoutils.crypto.spi.SecretMaterial
import com.sk.cryptoutils.crypto.provider.CryptoProviderRegistry
import com.sk.devutils.i18n.Messages
import com.sk.devutils.util.spi.OutputKind
import com.sk.devutils.util.spi.UtilityRequest
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.DERBMPString
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.ContentInfo
import org.bouncycastle.asn1.pkcs.Pfx
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.pkcs.SafeBag
import org.bouncycastle.asn1.pkcs.SecretBag
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.X509v2CRLBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.pkcs.PKCS12PfxPduBuilder
import org.bouncycastle.pkcs.PKCS12SafeBag
import org.bouncycastle.pkcs.PKCS12SafeBagBuilder
import org.bouncycastle.pkcs.PKCS12SecretBag
import org.bouncycastle.pkcs.jcajce.JcePKCS12MacCalculatorBuilder
import org.bouncycastle.pkcs.jcajce.JcePKCSPBEOutputEncryptorBuilder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.security.Key
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.KeyStoreSpi
import java.security.PrivateKey
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date
import java.util.Collections
import java.util.Enumeration
import java.util.concurrent.CancellationException
import java.util.zip.ZipInputStream
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import tools.jackson.databind.json.JsonMapper

class KeystoreToolTest {
    private val tool = KeystoreTool()

    private fun request(bytes: ByteArray, options: Map<String, String> = emptyMap(),
                        cancellation: CancellationToken = CancellationToken.NEVER) =
        UtilityRequest(bytes, null, options, Charsets.UTF_8, cancellation, ProgressSink.IGNORED)

    @Test
    fun `lists both keystore formats and their public certificate chains`() {
        for (type in listOf("JKS", "PKCS12")) {
            val input = store(type)
            val options = mapOf("type" to type, "password" to PASSWORD, "chain" to "true", "includePem" to "true")
            val result = tool.run(request(input, options))
            val entries = mapper.readTree(result.output).get("entries").associateBy { it.get("alias").asString() }
            assertEquals("PrivateKeyEntry", entries.getValue(KEY_ALIAS).get("type").asString())
            assertEquals("trustedCertEntry", entries.getValue("ca").get("type").asString())
            assertEquals(2, entries.getValue(KEY_ALIAS).get("certificates").size())
            assertEquals(1, entries.getValue("ca").get("certificates").size())
            assertTrue(entries.getValue(KEY_ALIAS).get("created").asString().endsWith("Z"))
            assertTrue(entries.getValue(KEY_ALIAS).get("certificates")[0].get("pem").asString().contains("BEGIN CERTIFICATE"))
            if (type == "PKCS12") {
                assertEquals("SecretKeyEntry", entries.getValue("secret").get("type").asString())
                assertEquals(0, entries.getValue("secret").get("certificates").size())
            }

            @Test
            fun `inspects a keystore from a file URI`() {
                val path = Files.createTempFile("dev-utils-keystore-uri", ".p12")
                try {
                    Files.write(path, store("PKCS12"))
                    val options = mapOf("action" to "inspectUri", "type" to "PKCS12", "password" to PASSWORD)
                    val result = tool.run(request(ByteArray(0), options + ("uri" to path.toUri().toString())))
                    val entries = mapper.readTree(result.output)["entries"]
                    assertTrue(entries.any { it["alias"].asString() == KEY_ALIAS })
                } finally {
                    Files.deleteIfExists(path)
                }
            }

            @Test
            fun `inspects a keystore from an HTTP URI`() {
                val bytes = store("PKCS12")
                val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
                val serverThread = Thread {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val headers = "HTTP/1.1 200 OK\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().apply {
                            write(headers.toByteArray(Charsets.ISO_8859_1))
                            write(bytes)
                            flush()
                        }
                    }
                }.apply {
                    isDaemon = true
                    start()
                }
                try {
                    val uri = "http://127.0.0.1:${server.localPort}/store.p12"
                    val options = mapOf("action" to "inspectUri", "type" to "PKCS12", "password" to PASSWORD)
                    val result = tool.run(request(ByteArray(0), options + ("uri" to uri)))
                    val entries = mapper.readTree(result.output)["entries"]
                    assertTrue(entries.any { it["alias"].asString() == KEY_ALIAS })
                } finally {
                    server.close()
                    serverThread.join(5000)
                }
            }

            @Test
            fun `URI inspection rejects unsupported schemes and embedded credentials`() {
                val options = mapOf("action" to "inspectUri", "type" to "PKCS12", "password" to PASSWORD)
                for (uri in listOf("ftp://example.com/store.p12", "https://user:password@example.com/store.p12")) {
                    assertFalse(tool.validate(request(ByteArray(0), options + ("uri" to uri))).isEmpty())
                }
            }
            assertFalse(String(result.output).contains("PRIVATE KEY"))
        }
    }

    @Test
    fun `listing can include key metadata with individual entry passwords`() {
        for (type in listOf("JKS", "PKCS12")) {
            val input = store(type, secretPassword = "secret-entry-password")
            val base = mapOf("type" to type, "password" to PASSWORD)
            val default = mapper.readTree(tool.run(request(input, base)).output)
            assertTrue(default["entries"].all { !it.has("key") })
            val options = base + mapOf(
                "includeKeyInfo" to "true",
                "sourceKeyPassword" to "entry-password",
                "sourceKeyPasswords" to if (type == "PKCS12") """{"secret":"secret-entry-password"}""" else "{}"
            )
            val result = tool.run(request(input, options))
            val entries = mapper.readTree(result.output)["entries"].associateBy { it["alias"].asString() }
            assertEquals("RSA", entries.getValue(KEY_ALIAS)["key"]["algorithm"].asString())
            assertEquals("PKCS#8", entries.getValue(KEY_ALIAS)["key"]["format"].asString())
            assertFalse(entries.getValue("ca").has("key"))
            if (type == "PKCS12") {
                assertEquals("AES", entries.getValue("secret")["key"]["algorithm"].asString())
                assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + ("sourceKeyPasswords" to "{}"))) }
            }
            assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + ("sourceKeyPassword" to "wrong"))) }
            assertFalse(result.output.toString(Charsets.UTF_8).contains("entry-password"))
        }
    }

    @Test
    fun `inspects protected PKCS12 safe bags without revealing private values`() {
        val provider = CryptoProviderRegistry.provider()
        val password = PASSWORD.toCharArray()
        val certificate = PKCS12SafeBagBuilder(X509CertificateHolder(root.encoded))
            .addBagAttribute(PKCS12SafeBag.friendlyNameAttribute, DERBMPString("root"))
            .build()
        val crl = X509v2CRLBuilder(X500Name.getInstance(root.subjectX500Principal.encoded), Date(1_700_000_000_000))
            .addCRLEntry(BigInteger.TEN, Date(1_700_000_000_000), 1)
            .build(JcaContentSignerBuilder("SHA256withRSA").build(rootPair.private))
        val nested = PKCS12SafeBag(SafeBag(PKCSObjectIdentifiers.safeContentsBag,
            DERSequence(PKCS12SafeBagBuilder(crl).build().toASN1Structure()), null))
        val secret = PKCS12SafeBagBuilder(PKCS12SecretBag(
            SecretBag(PKCSObjectIdentifiers.data, DEROctetString("synthetic-secret-value".toByteArray()))
        )).build()
        val privateKey = PKCS12SafeBagBuilder(PrivateKeyInfo.getInstance(leafPair.private.encoded)).build()
        val encryptor = JcePKCSPBEOutputEncryptorBuilder(PKCSObjectIdentifiers.pbeWithSHAAnd3_KeyTripleDES_CBC)
            .setProvider(provider).build(password)
        val bytes = PKCS12PfxPduBuilder().addData(privateKey)
            .addEncryptedData(encryptor, arrayOf(certificate, nested, secret))
            .build(JcePKCS12MacCalculatorBuilder().setProvider(provider), password).encoded
        val options = mapOf("action" to "inspectBags", "type" to "PKCS12", "password" to PASSWORD, "includePem" to "true")
        val result = tool.run(request(bytes, options))
        val json = mapper.readTree(result.output)
        assertTrue(json["macVerified"].asBoolean())
        assertTrue(json["macAlgorithmOid"].asString().isNotBlank())
        val contents = json["contents"]
        assertEquals("privateKey", contents[0]["bags"][0]["type"].asString())
        assertEquals(PKCSObjectIdentifiers.rsaEncryption.id, contents[0]["bags"][0]["algorithmOid"].asString())
        val bags = contents[1]["bags"]
        assertEquals(PKCSObjectIdentifiers.pbeWithSHAAnd3_KeyTripleDES_CBC.id, contents[1]["encryptionOid"].asString())
        assertEquals("root", bags[0]["friendlyName"].asString())
        assertTrue(bags[0]["pem"].asString().contains("BEGIN CERTIFICATE"))
        assertEquals("crl", bags[1]["bags"][0]["type"].asString())
        assertEquals(1, bags[1]["bags"][0]["revokedEntries"].asInt())
        assertTrue(bags[1]["bags"][0]["pem"].asString().contains("BEGIN X509 CRL"))
        assertEquals("secret", bags[2]["type"].asString())
        assertFalse(result.output.toString(Charsets.UTF_8).contains("synthetic-secret-value"))
        assertFalse(result.output.toString(Charsets.UTF_8).contains("BEGIN PRIVATE KEY"))
        assertFailsWith<IllegalArgumentException> { tool.run(request(bytes, options + ("password" to "wrong"))) }
        assertTrue(tool.validate(request(bytes, options + ("type" to "JKS"))).isNotEmpty())
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(bytes, options, cancelled)) }
    }

    @Test
    fun `safe bag inspection warns when integrity protection is absent`() {
        val certificate = PKCS12SafeBagBuilder(X509CertificateHolder(root.encoded)).build()
        val emptyCrl = X509v2CRLBuilder(X500Name.getInstance(root.subjectX500Principal.encoded), Date(1_700_000_000_000))
            .build(JcaContentSignerBuilder("SHA256withRSA").build(rootPair.private))
        val unknown = PKCS12SafeBag(SafeBag(ASN1ObjectIdentifier("1.2.3.4"), DEROctetString("hidden".toByteArray()), null))
        val bytes = PKCS12PfxPduBuilder().addData(certificate).addData(PKCS12SafeBagBuilder(emptyCrl).build())
            .addData(unknown).build(null, null).encoded
        val result = tool.run(request(bytes, mapOf("action" to "inspectBags", "type" to "PKCS12")))
        val json = mapper.readTree(result.output)
        assertFalse(json["macVerified"].asBoolean())
        assertEquals(0, json["contents"][1]["bags"][0]["revokedEntries"].asInt())
        assertEquals("1.2.3.4", json["contents"][2]["bags"][0]["oid"].asString())
        assertFalse(result.output.toString(Charsets.UTF_8).contains("hidden"))
        assertTrue(result.warnings.any { it.contains("no integrity MAC") })
        assertFailsWith<IllegalArgumentException> {
            tool.run(request(bytes + byteArrayOf(0), mapOf("action" to "inspectBags", "type" to "PKCS12")))
        }
        val unsupported = Pfx(ContentInfo(PKCSObjectIdentifiers.signedData, DERSequence()), null).encoded
        assertFailsWith<IllegalArgumentException> {
            tool.run(request(unsupported, mapOf("action" to "inspectBags", "type" to "PKCS12")))
        }
    }

    @Test
    fun `exports leaf DER and full PEM chain as independently readable certificates`() {
        val input = store("PKCS12")
        val options = mapOf("type" to "PKCS12", "password" to PASSWORD, "action" to "export", "alias" to KEY_ALIAS)
        val der = tool.run(request(input, options + ("format" to "DER")))
        assertEquals(OutputKind.BINARY, der.outputKind)
        assertContentEquals(leaf.encoded, der.output)
        val pem = tool.run(request(input, options + ("chain" to "true")))
        val decoded = CertificateFactory.getInstance("X.509").generateCertificates(ByteArrayInputStream(pem.output)).toList()
        assertEquals(2, decoded.size)
        assertContentEquals(leaf.encoded, decoded[0].encoded)
        assertContentEquals(root.encoded, decoded[1].encoded)
        val defaultListing = mapper.readTree(tool.run(request(input, options + ("action" to "list"))).output)
        val entry = defaultListing.get("entries").first { it.get("alias").asString() == KEY_ALIAS }
        assertEquals(1, entry.get("certificates").size())
        assertFalse(entry.get("certificates")[0].has("pem"))
    }

    @Test
    fun `extracts an encrypted private key and complete chain without changing the source`() {
        for (type in listOf("JKS", "PKCS12")) {
            val input = store(type)
            val original = input.copyOf()
            val result = tool.run(request(input, extractionOptions(type)))
            assertContentEquals(original, input)
            assertEquals(OutputKind.BINARY, result.outputKind)
            assertEquals("zip", result.fileExtension)
            val files = mutableMapOf<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(result.output)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    files[entry.name] = zip.readBytes()
                }
            }
            assertEquals(setOf("private-key.pem", "certificate-chain.pem"), files.keys)
            val pem = files.getValue("private-key.pem").toString(Charsets.US_ASCII)
            assertTrue(pem.contains("BEGIN ENCRYPTED PRIVATE KEY"))
            assertFalse(KeyLoader().load(KeySource.Text(pem), KeyLoadHints(password = "wrong".toCharArray())).succeeded)
            val loaded = KeyLoader().load(KeySource.Text(pem), KeyLoadHints(password = "output-password".toCharArray()))
            val privateKey = (loaded.material as KeyMaterial.Pair).privateKey.bytes
            assertContentEquals(leafPair.private.encoded, privateKey)
            val chain = CertificateFactory.getInstance("X.509")
                .generateCertificates(ByteArrayInputStream(files.getValue("certificate-chain.pem"))).toList()
            assertEquals(listOf(leaf, root), chain)
            assertTrue(result.warnings.any { it.contains("not encrypted") })
        }
    }

    @Test
    fun `extraction rejects unconfirmed invalid and unrecoverable requests`() {
        val input = store("PKCS12")
        val options = extractionOptions("PKCS12")
        for (change in listOf(
            mapOf("confirmExtract" to "false"), mapOf("extractPassword" to ""),
            mapOf("repeatExtractPassword" to "different")
        )) assertTrue(tool.validate(request(input, options + change)).isNotEmpty())
        for (change in listOf(
            mapOf("alias" to "missing"), mapOf("alias" to "ca"), mapOf("alias" to "secret"),
            mapOf("sourceKeyPassword" to "wrong")
        )) assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + change)) }
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(input, options, cancelled)) }
    }

    @Test
    fun `creates a verifiable PKCS12 from encrypted and unencrypted private keys`() {
        val material = KeyMaterial.PrivateOnly(SecretMaterial(leafPair.private.encoded, KeyFormat.DER))
        val writer = KeyWriter()
        for (encryption in listOf(null, KeyEncryption("input-password".toCharArray()))) {
            val input = writer.export(material, KeyExportRequest(KeyFormat.PEM, KeyScope.PRIVATE, encryption = encryption)).bytes
            val original = input.copyOf()
            val options = bundleOptions() + ("bundleInputPassword" to if (encryption == null) "" else "input-password")
            val result = tool.run(request(input, options))
            assertContentEquals(original, input)
            assertEquals(OutputKind.BINARY, result.outputKind)
            assertEquals("p12", result.fileExtension)
            val output = KeyStore.getInstance("PKCS12").also {
                it.load(ByteArrayInputStream(result.output), "new-bundle-password".toCharArray())
            }
            assertEquals(setOf("example"), output.aliases().toList().toSet())
            assertContentEquals(leafPair.private.encoded, output.getKey("example", "new-bundle-password".toCharArray()).encoded)
            assertEquals(listOf(leaf, root), output.getCertificateChain("example").toList())
            assertTrue(result.warnings.any { it.contains("trust") })
        }
    }

    @Test
    fun `bundle creation rejects mismatches wrong passwords malformed inputs and missing confirmation`() {
        val writer = KeyWriter()
        val input = writer.export(KeyMaterial.PrivateOnly(SecretMaterial(leafPair.private.encoded, KeyFormat.DER)),
            KeyExportRequest(KeyFormat.PEM, KeyScope.PRIVATE, encryption = KeyEncryption("input-password".toCharArray()))).bytes
        val options = bundleOptions() + ("bundleInputPassword" to "input-password")
        for (change in listOf(
            mapOf("confirmBundle" to "false"), mapOf("bundlePassword" to ""),
            mapOf("repeatBundlePassword" to "different"), mapOf("alias" to "")
        )) assertTrue(tool.validate(request(input, options + change)).isNotEmpty())
        for (change in listOf(
            mapOf("bundleInputPassword" to "wrong"), mapOf("bundleChain" to KeystoreTool.pem(root)),
            mapOf("bundleChain" to KeystoreTool.pem(root) + KeystoreTool.pem(leaf)),
            mapOf("bundleChain" to KeystoreTool.pem(leaf) + "garbage")
        )) assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + change)) }
        assertFailsWith<IllegalArgumentException> { tool.run(request(input + input, options)) }
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(input, options, cancelled)) }
    }

    @Test
    fun `bundle creation accepts EC and Ed25519 keys`() {
        for (algorithm in listOf("EC", "Ed25519")) {
            val generator = KeyPairGenerator.getInstance(algorithm)
            if (algorithm == "EC") generator.initialize(256)
            val pair = generator.generateKeyPair()
            val certificate = certificate("CN=Leaf", "CN=Root", pair, rootPair, 3)
            val key = KeyWriter().export(KeyMaterial.PrivateOnly(SecretMaterial(pair.private.encoded, KeyFormat.DER)),
                KeyExportRequest(KeyFormat.PEM, KeyScope.PRIVATE)).bytes
            val result = tool.run(request(key, bundleOptions() + ("bundleChain" to (KeystoreTool.pem(certificate) + KeystoreTool.pem(root)))))
            val output = KeyStore.getInstance("PKCS12").also {
                it.load(ByteArrayInputStream(result.output), "new-bundle-password".toCharArray())
            }
            val recovered = output.getKey("example", "new-bundle-password".toCharArray()) as PrivateKey
            val signer = Signature.getInstance(if (algorithm == "EC") "SHA256withECDSA" else "Ed25519")
            signer.initSign(recovered)
            signer.update(byteArrayOf(1, 2, 3))
            val signature = signer.sign()
            signer.initVerify(pair.public)
            signer.update(byteArrayOf(1, 2, 3))
            assertTrue(signer.verify(signature))
        }
    }

    @Test
    fun `rejects invalid passwords formats aliases and incompatible chain export`() {
        val input = store("PKCS12")
        val options = mapOf("type" to "PKCS12", "password" to PASSWORD, "action" to "export", "alias" to KEY_ALIAS)
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + ("password" to "wrong"))) }
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + ("type" to "JKS"))) }
        assertFailsWith<IllegalArgumentException> { tool.run(request(store("JKS"), options)) }
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + ("alias" to "missing"))) }
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + ("alias" to "secret"))) }
        assertTrue(tool.validate(request(input, options + mapOf("format" to "DER", "chain" to "true"))).isNotEmpty())
        assertTrue(tool.validate(request(input, options + ("action" to "invalid"))).isNotEmpty())
        assertTrue(tool.validate(request(ByteArray(0))).isNotEmpty())
        assertTrue(tool.validate(request(ByteArray(16_000_001))).isNotEmpty())
    }

    @Test
    fun `empty stores and intentionally empty passwords are supported`() {
        val empty = KeyStore.getInstance("JKS").also { it.load(null, null) }
        val input = ByteArrayOutputStream().also { empty.store(it, charArrayOf()) }.toByteArray()
        val report = mapper.readTree(tool.run(request(input, mapOf("type" to "JKS"))).output)
        assertEquals(0, report.get("entries").size())
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, mapOf("type" to "JKS", "password" to "wrong"))) }
    }

    @Test
    fun `migrates a whole store with independent entry passwords and preserves keys and chains`() {
        val input = store("PKCS12", "another-entry-password")
        val original = input.copyOf()
        val result = tool.run(request(input, migrationOptions() + mapOf(
            "type" to "PKCS12",
            "sourceKeyPasswords" to mapper.writeValueAsString(mapOf("secret" to "another-entry-password"))
        )))
        assertContentEquals(original, input)
        assertEquals(OutputKind.BINARY, result.outputKind)
        assertEquals("p12", result.fileExtension)
        val migrated = KeyStore.getInstance("PKCS12").also {
            it.load(ByteArrayInputStream(result.output), "new-store-password".toCharArray())
        }
        assertEquals(setOf(KEY_ALIAS, "ca", "secret"), migrated.aliases().toList().toSet())
        assertContentEquals(leafPair.private.encoded, migrated.getKey(KEY_ALIAS, "new-key-password".toCharArray()).encoded)
        assertContentEquals(ByteArray(16), migrated.getKey("secret", "new-key-password".toCharArray()).encoded)
        assertEquals(listOf(leaf, root), migrated.getCertificateChain(KEY_ALIAS).toList())
        assertEquals(root, migrated.getCertificate("ca"))
        assertTrue(result.warnings.isNotEmpty())
    }

    @Test
    fun `migrates one key from JKS to PKCS12 and back`() {
        val first = tool.run(request(store("JKS"), migrationOptions() + mapOf(
            "scope" to "single", "alias" to KEY_ALIAS
        )))
        val second = tool.run(request(first.output, migrationOptions() + mapOf(
            "type" to "PKCS12", "password" to "new-store-password", "sourceKeyPassword" to "new-key-password",
            "destinationType" to "JKS", "destinationPassword" to PASSWORD, "destinationKeyPassword" to "entry-password"
        )))
        val migrated = KeyStore.getInstance("JKS").also {
            it.load(ByteArrayInputStream(second.output), PASSWORD.toCharArray())
        }
        assertEquals(setOf(KEY_ALIAS), migrated.aliases().toList().toSet())
        assertContentEquals(leafPair.private.encoded, migrated.getKey(KEY_ALIAS, "entry-password".toCharArray()).encoded)
        assertEquals(listOf(leaf, root), migrated.getCertificateChain(KEY_ALIAS).toList())
    }

    @Test
    fun `rejects invalid overrides wrong passwords and unsupported destination entries`() {
        val input = store("PKCS12", "another-entry-password")
        val options = migrationOptions() + ("type" to "PKCS12")
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options)) }
        assertFailsWith<IllegalArgumentException> {
            tool.run(request(input, options + ("sourceKeyPasswords" to """{"secret":"a","secret":"b"}""")))
        }
        assertFailsWith<IllegalArgumentException> {
            tool.run(request(input, options + ("sourceKeyPasswords" to """{"missing":"password"}""")))
        }
        assertFailsWith<IllegalArgumentException> {
            tool.run(request(input, options + ("sourceKeyPasswords" to """{"secret":123}""")))
        }
        assertFailsWith<IllegalArgumentException> {
            tool.run(request(input, options + ("sourceKeyPasswords" to """{"secret":"another-entry-password"} {}""")))
        }
        assertFailsWith<IllegalArgumentException> {
            tool.run(request(input, options + mapOf(
                "sourceKeyPasswords" to """{"secret":"another-entry-password"}""", "destinationType" to "JKS"
            )))
        }
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + mapOf("scope" to "single", "alias" to "missing"))) }
    }

    @Test
    fun `cancellation during migration does not return a partial store`() {
        val cancelled = object : CancellationToken {
            private var checks = 0
            override val cancelled: Boolean get() = ++checks > 2
        }
        assertFailsWith<CancellationException> { tool.run(request(store("JKS"), migrationOptions(), cancelled)) }
    }

    @Test
    fun `rejects source aliases that collide in the destination provider`() {
        val source = object : KeyStore(CaseSensitiveStore(), null, "test") {}.also { it.load(null, charArrayOf()) }
        val error = assertFailsWith<IllegalArgumentException> {
            KeystoreMigration.migrate(source, "JKS", request(ByteArray(0), migrationOptions()))
        }
        assertEquals(Messages.text("utility.keystore.error.aliasCollision"), error.message)
    }

    @Test
    fun `removes a certificate from a new JKS without changing retained key or input`() {
        val input = store("JKS")
        val original = input.copyOf()
        val options = managementOptions("delete", "JKS", "ca")
        val result = tool.run(request(input, options))
        assertContentEquals(original, input)
        val output = KeyStore.getInstance("JKS").also { it.load(ByteArrayInputStream(result.output), PASSWORD.toCharArray()) }
        assertEquals(setOf(KEY_ALIAS), output.aliases().toList().toSet())
        assertContentEquals(leafPair.private.encoded, output.getKey(KEY_ALIAS, "entry-password".toCharArray()).encoded)
        assertEquals(listOf(leaf, root), output.getCertificateChain(KEY_ALIAS).toList())
    }

    @Test
    fun `renames independently protected PKCS12 entries and keeps original passwords`() {
        val input = store("PKCS12", "another-entry-password")
        val options = managementOptions("rename", "PKCS12", "secret") + mapOf(
            "newAlias" to "Renamed-Secret", "sourceKeyPasswords" to """{"secret":"another-entry-password"}"""
        )
        val result = tool.run(request(input, options))
        val output = KeyStore.getInstance("PKCS12").also { it.load(ByteArrayInputStream(result.output), PASSWORD.toCharArray()) }
        val renamed = result.details.getValue("newAlias")
        assertEquals(setOf(KEY_ALIAS, "ca", renamed), output.aliases().toList().toSet())
        assertContentEquals(ByteArray(16), output.getKey(renamed, "another-entry-password".toCharArray()).encoded)
        assertContentEquals(leafPair.private.encoded, output.getKey(KEY_ALIAS, "entry-password".toCharArray()).encoded)
        assertEquals(listOf(leaf, root), output.getCertificateChain(KEY_ALIAS).toList())
        assertFalse(output.containsAlias("secret"))
    }

    @Test
    fun `deleting a key does not require the deleted key password`() {
        val input = store("PKCS12", "another-entry-password")
        val options = managementOptions("delete", "PKCS12", KEY_ALIAS) + mapOf(
            "sourceKeyPassword" to "another-entry-password"
        )
        val output = tool.run(request(input, options))
        val store = KeyStore.getInstance("PKCS12").also { it.load(ByteArrayInputStream(output.output), PASSWORD.toCharArray()) }
        assertEquals(setOf("ca", "secret"), store.aliases().toList().toSet())
        assertContentEquals(ByteArray(16), store.getKey("secret", "another-entry-password".toCharArray()).encoded)
    }

    @Test
    fun `changes store passwords while retaining independent entry passwords`() {
        for (type in listOf("JKS", "PKCS12")) {
            val input = store(type, "another-entry-password")
            val original = input.copyOf()
            val options = managementOptions(KeystoreTool.CHANGE_STORE_PASSWORD, type, "") + mapOf(
                "newPassword" to "new-store-password", "repeatPassword" to "new-store-password"
            ) + if (type == "PKCS12") mapOf("sourceKeyPasswords" to """{"secret":"another-entry-password"}""") else emptyMap()
            val output = tool.run(request(input, options))
            assertContentEquals(original, input)
            assertFailsWith<java.io.IOException> {
                KeyStore.getInstance(type).load(ByteArrayInputStream(output.output), PASSWORD.toCharArray())
            }
            val store = KeyStore.getInstance(type).also {
                it.load(ByteArrayInputStream(output.output), "new-store-password".toCharArray())
            }
            assertContentEquals(leafPair.private.encoded, store.getKey(KEY_ALIAS, "entry-password".toCharArray()).encoded)
            assertEquals(root, store.getCertificate("ca"))
            if (type == "PKCS12") {
                assertContentEquals(ByteArray(16), store.getKey("secret", "another-entry-password".toCharArray()).encoded)
            }
            assertFalse(output.details.values.any { it.contains("new-store-password") })
        }
    }

    @Test
    fun `changes one key password without changing the others`() {
        for (type in listOf("JKS", "PKCS12")) {
            val input = store(type, "another-entry-password")
            val original = input.copyOf()
            val options = managementOptions(KeystoreTool.CHANGE_KEY_PASSWORD, type, KEY_ALIAS) + mapOf(
                "newPassword" to "new-entry-password", "repeatPassword" to "new-entry-password"
            ) + if (type == "PKCS12") mapOf("sourceKeyPasswords" to """{"secret":"another-entry-password"}""") else emptyMap()
            val output = tool.run(request(input, options))
            assertContentEquals(original, input)
            val store = KeyStore.getInstance(type).also { it.load(ByteArrayInputStream(output.output), PASSWORD.toCharArray()) }
            assertFailsWith<UnrecoverableKeyException> { store.getKey(KEY_ALIAS, "entry-password".toCharArray()) }
            assertContentEquals(leafPair.private.encoded, store.getKey(KEY_ALIAS, "new-entry-password".toCharArray()).encoded)
            assertEquals(listOf(leaf, root), store.getCertificateChain(KEY_ALIAS).toList())
            if (type == "PKCS12") {
                assertContentEquals(ByteArray(16), store.getKey("secret", "another-entry-password".toCharArray()).encoded)
            }
        }
        val input = store("PKCS12", "another-entry-password")
        val options = managementOptions(KeystoreTool.CHANGE_KEY_PASSWORD, "PKCS12", "secret") + mapOf(
            "newPassword" to "new-secret-password", "repeatPassword" to "new-secret-password",
            "sourceKeyPasswords" to """{"secret":"another-entry-password"}"""
        )
        val output = tool.run(request(input, options))
        val store = KeyStore.getInstance("PKCS12").also { it.load(ByteArrayInputStream(output.output), PASSWORD.toCharArray()) }
        assertContentEquals(ByteArray(16), store.getKey("secret", "new-secret-password".toCharArray()).encoded)
        assertContentEquals(leafPair.private.encoded, store.getKey(KEY_ALIAS, "entry-password".toCharArray()).encoded)
    }

    @Test
    fun `password changes reject missing confirmation invalid passwords and non-key entries`() {
        val input = store("JKS")
        val options = managementOptions(KeystoreTool.CHANGE_KEY_PASSWORD, "JKS", KEY_ALIAS) +
            mapOf("newPassword" to "new-password", "repeatPassword" to "new-password")
        assertTrue(tool.validate(request(input, options + ("confirmChange" to "false"))).isNotEmpty())
        assertTrue(tool.validate(request(input, options + ("newPassword" to ""))).isNotEmpty())
        assertTrue(tool.validate(request(input, options + ("repeatPassword" to "other"))).isNotEmpty())
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + ("alias" to "ca"))) }
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + ("alias" to "missing"))) }
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + ("sourceKeyPassword" to "wrong"))) }
    }

    @Test
    fun `imports a protected UTF8 password without changing existing entries`() {
        val input = store("PKCS12", "another-entry-password")
        val original = input.copyOf()
        val options = managementOptions(KeystoreTool.IMPORT_PASSWORD, "PKCS12", "Imported") + mapOf(
            "newPassword" to "protect-entry", "repeatPassword" to "protect-entry",
            "importValue" to "caf\u00e9-\uD83D\uDE00", "repeatImportValue" to "caf\u00e9-\uD83D\uDE00",
            "importFormat" to "UTF8",
            "sourceKeyPasswords" to """{"secret":"another-entry-password"}"""
        )
        val output = tool.run(request(input, options))
        assertContentEquals(original, input)
        val store = KeyStore.getInstance("PKCS12").also { it.load(ByteArrayInputStream(output.output), PASSWORD.toCharArray()) }
        val alias = output.details.getValue("newAlias")
        val secret = store.getKey(alias, "protect-entry".toCharArray())
        assertEquals("HMACSHA256", secret.algorithm.uppercase())
        assertContentEquals("caf\u00e9-\uD83D\uDE00".toByteArray(Charsets.UTF_8), secret.encoded)
        assertFailsWith<UnrecoverableKeyException> { store.getKey(alias, "wrong-password".toCharArray()) }
        assertContentEquals(leafPair.private.encoded, store.getKey(KEY_ALIAS, "entry-password".toCharArray()).encoded)
        assertContentEquals(ByteArray(16), store.getKey("secret", "another-entry-password".toCharArray()).encoded)
        assertFalse(output.details.values.any { it.contains("caf\u00e9") || it.contains("protect-entry") })
    }

    @Test
    fun `imports keytool compatible PBE password entries`() {
        val options = managementOptions(KeystoreTool.IMPORT_PASSWORD, "PKCS12", "new") + mapOf(
            "newPassword" to "protect-entry", "repeatPassword" to "protect-entry",
            "importValue" to "printable-password", "repeatImportValue" to "printable-password"
        )
        val output = tool.run(request(store("PKCS12"), options))
        val store = KeyStore.getInstance("PKCS12").also { it.load(ByteArrayInputStream(output.output), PASSWORD.toCharArray()) }
        val secret = store.getKey(output.details.getValue("newAlias"), "protect-entry".toCharArray())
        assertTrue(secret.algorithm.startsWith("PBE", ignoreCase = true))
        assertContentEquals("printable-password".toByteArray(Charsets.UTF_8), secret.encoded)
    }

    @Test
    fun `password import rejects JKS collisions invalid values and wrong retained passwords`() {
        val input = store("PKCS12")
        val options = managementOptions(KeystoreTool.IMPORT_PASSWORD, "PKCS12", "new") + mapOf(
            "newPassword" to "protect-entry", "repeatPassword" to "protect-entry",
            "importValue" to "value", "repeatImportValue" to "value"
        )
        assertTrue(tool.validate(request(input, options + ("type" to "JKS"))).isNotEmpty())
        assertTrue(tool.validate(request(input, options + ("importValue" to "\uD800"))).isNotEmpty())
        assertTrue(tool.validate(request(input, options + ("importValue" to "\u00e9"))).isNotEmpty())
        assertTrue(tool.validate(request(input, options + ("importValue" to "a".repeat(4097)))).isNotEmpty())
        assertTrue(tool.validate(request(input, options + ("repeatImportValue" to "other"))).isNotEmpty())
        assertTrue(tool.validate(request(input, options + ("confirmChange" to "false"))).isNotEmpty())
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + ("alias" to "SECRET"))) }
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + ("sourceKeyPassword" to "wrong"))) }
    }

    @Test
    fun `management requires confirmation correct retained passwords and a noncolliding alias`() {
        val input = store("PKCS12", "another-entry-password")
        val options = managementOptions("rename", "PKCS12", "ca") + ("newAlias" to "renamed")
        assertTrue(tool.validate(request(input, options + ("confirmChange" to "false"))).isNotEmpty())
        for (alias in listOf("x".repeat(4097), "\uD800")) {
            assertEquals(KeystoreTool.NEW_ALIAS, tool.validate(request(input, options + ("newAlias" to alias))).single().optionKey)
        }
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options)) }
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + ("newAlias" to "SECRET"))) }
        assertFailsWith<IllegalArgumentException> { tool.run(request(input, options + ("newAlias" to " "))) }
        assertFailsWith<IllegalArgumentException> {
            tool.run(request(input, options + ("sourceKeyPasswords" to """{"missing":"password"}""")))
        }
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(input, options, cancelled)) }
    }

    private fun managementOptions(action: String, type: String, alias: String) = mapOf(
        "action" to action, "type" to type, "password" to PASSWORD, "alias" to alias,
        "sourceKeyPassword" to "entry-password", "confirmChange" to "true"
    )

    private fun extractionOptions(type: String) = mapOf(
        "action" to "extractPrivate", "type" to type, "password" to PASSWORD, "alias" to KEY_ALIAS,
        "sourceKeyPassword" to "entry-password", "confirmExtract" to "true",
        "extractPassword" to "output-password", "repeatExtractPassword" to "output-password"
    )

    private fun bundleOptions() = mapOf(
        "action" to "createBundle", "alias" to "example", "bundleChain" to KeystoreTool.pem(leaf) + KeystoreTool.pem(root),
        "confirmBundle" to "true", "bundlePassword" to "new-bundle-password", "repeatBundlePassword" to "new-bundle-password"
    )

    private fun migrationOptions() = mapOf(
        "action" to "migrate", "type" to "JKS", "password" to PASSWORD, "sourceKeyPassword" to "entry-password",
        "destinationType" to "PKCS12", "destinationPassword" to "new-store-password", "destinationKeyPassword" to "new-key-password"
    )

    private class CaseSensitiveStore : KeyStoreSpi() {
        private val aliases = listOf("Certificate", "certificate")
        override fun engineAliases(): Enumeration<String> = Collections.enumeration(aliases)
        override fun engineContainsAlias(alias: String?): Boolean = alias in aliases
        override fun engineSize(): Int = aliases.size
        override fun engineIsKeyEntry(alias: String?): Boolean = false
        override fun engineIsCertificateEntry(alias: String?): Boolean = alias in aliases
        override fun engineGetCertificate(alias: String?): Certificate? = if (alias in aliases) root else null
        override fun engineGetCertificateAlias(certificate: Certificate?): String? = aliases.firstOrNull { certificate == root }
        override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
        override fun engineGetCreationDate(alias: String?): Date? = null
        override fun engineGetKey(alias: String?, password: CharArray?): Key? = null
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineStore(stream: OutputStream?, password: CharArray?): Unit = throw UnsupportedOperationException()
        override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?): Unit =
            throw UnsupportedOperationException()
        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?): Unit =
            throw UnsupportedOperationException()
        override fun engineSetCertificateEntry(alias: String?, certificate: Certificate?): Unit = throw UnsupportedOperationException()
        override fun engineDeleteEntry(alias: String?): Unit = throw UnsupportedOperationException()
    }

    @Test
    fun `sample works and cancellation is honored`() {
        val example = tool.descriptor.examples.single()
        val output = tool.run(request(example.binaryInput!!.bytes, example.options))
        assertEquals(1, mapper.readTree(output.output).get("entries").size())
        val cancelled = object : CancellationToken { override val cancelled = true }
        assertFailsWith<CancellationException> { tool.run(request(example.binaryInput.bytes, example.options, cancelled)) }
    }

    companion object {
        private const val PASSWORD = "store-password"
        private const val KEY_ALIAS = "private\nalias"
        private val mapper = JsonMapper.builder().build()
        private val rootPair: KeyPair = keyPair()
        private val leafPair: KeyPair = keyPair()
        private val root: X509Certificate = certificate("CN=Root", "CN=Root", rootPair, rootPair, 1)
        private val leaf: X509Certificate = certificate("CN=Leaf", "CN=Root", leafPair, rootPair, 2)

        private fun keyPair(): KeyPair = KeyPairGenerator.getInstance("RSA").also { it.initialize(2048) }.generateKeyPair()

        private fun certificate(subject: String, issuer: String, pair: KeyPair, signer: KeyPair, serial: Long): X509Certificate {
            val builder = JcaX509v3CertificateBuilder(
                X500Name(issuer), BigInteger.valueOf(serial), Date(1_700_000_000_000),
                Date(1_900_000_000_000), X500Name(subject), pair.public
            )
            return JcaX509CertificateConverter().getCertificate(
                builder.build(JcaContentSignerBuilder("SHA256withRSA").build(signer.private))
            )
        }

        private fun store(type: String, secretPassword: String = "entry-password"): ByteArray {
            val store = KeyStore.getInstance(type).also { it.load(null, null) }
            store.setKeyEntry(KEY_ALIAS, leafPair.private, "entry-password".toCharArray(), arrayOf(leaf, root))
            store.setCertificateEntry("ca", root)
            if (type == "PKCS12") {
                val protection = KeyStore.PasswordProtection(secretPassword.toCharArray())
                try {
                    store.setEntry("secret", KeyStore.SecretKeyEntry(SecretKeySpec(ByteArray(16), "AES")), protection)
                } finally {
                    protection.destroy()
                }
            }
            return ByteArrayOutputStream().also { store.store(it, PASSWORD.toCharArray()) }.toByteArray()
        }
    }
}
