package com.sk.devutils.util.examples

internal object ExampleSamples {

    const val SECRET = "dev-utils-sample-secret-key-0123456789"

    const val TOKEN =
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIiwibmFtZSI6IkpvaG4gRG9lIiwiaWF0IjoxNTE2MjM5MDIyfQ." +
            "InSiG9gHo7BNYoURL_VjMymVJ9xJrXY-FSFte2600g0"

    const val CLAIMS = "{\"sub\":\"1234567890\",\"name\":\"John Doe\",\"role\":\"tester\"}"

    const val AES_KEY_HEX = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"

    const val CERTIFICATE =
        "-----BEGIN CERTIFICATE-----\n" +
            "MIIBwDCCAWegAwIBAgIUR2e6a+49dcn7/jiAc3iVN7gSTr8wCgYIKoZIzj0EAwIw\n" +
            "MzEVMBMGA1UEAwwMZXhhbXBsZS50ZXN0MRowGAYDVQQKDBFEZXYgVXRpbHMgU2Ft\n" +
            "cGxlczAgFw0yNjExMjgyMzM3NTBaGA8yMTI2MTEwNDIzMzc1MFowMzEVMBMGA1UE\n" +
            "AwwMZXhhbXBsZS50ZXN0MRowGAYDVQQKDBFEZXYgVXRpbHMgU2FtcGxlczBZMBMG\n" +
            "ByqGSM49AgEGCCqGSM49AwEHA0IABGwIcV27GxIftx4Qma0KgzVzwTd2KdYFfqLj\n" +
            "h7XwDqu+gn1CUaGNE6zozI+KXlabdFgs2GOEZd8TyvZJ7CjqNfijVzBVMCkGA1Ud\n" +
            "EQQiMCCCDGV4YW1wbGUudGVzdIIQd3d3LmV4YW1wbGUudGVzdDAJBgNVHRMEAjAA\n" +
            "MB0GA1UdDgQWBBQYS3BUJhLOgnccw0xvixS0eFcQujAKBggqhkjOPQQDAgNHADBE\n" +
            "AiApnDqFQySAX8GA54t8lmeBXCbhobaQ06iKk9IBneIwCgIgAx55SQSxFcyUb+Em\n" +
            "3f4d3R4dOXqRfYmMQXAqSSD/FdQ=\n" +
            "-----END CERTIFICATE-----"

    const val CSR =
        "-----BEGIN NEW CERTIFICATE REQUEST-----\n" +
            "MIIBIDCBxwIBADAcMRowGAYDVQQDExFEZXYgVXRpbHMgVGVzdCBDQTBZMBMGByqG\n" +
            "SM49AgEGCCqGSM49AwEHA0IABCVQg4JlRQ/MhwesUnu3SoN5//F5JaFT2zRk3KMG\n" +
            "wbOn2Jgh5C8vKC9//2fMK7TdxgqCTdjUWOWDZPDZu26xQ7OgSTBHBgkqhkiG9w0B\n" +
            "CQ4xOjA4MB0GA1UdDgQWBBScthpnJymQ6PVAmzesDlcehdm2hTAXBgNVHREEEDAO\n" +
            "ggxleGFtcGxlLnRlc3QwCgYIKoZIzj0EAwMDSAAwRQIgR9e9nVai6g8flaqCtFYM\n" +
            "h2eHP0rGMRfBze/CoJgrSmACIQDP89gX50YKByZyRx8Pm+t5naeO8FR/uMiQb3N4\n" +
            "N+uBGQ==\n" +
            "-----END NEW CERTIFICATE REQUEST-----"

    const val CRL =
        "-----BEGIN X509 CRL-----\n" +
            "MIHHMG8CAQEwCgYIKoZIzj0EAwMwHDEaMBgGA1UEAxMRRGV2IFV0aWxzIFRlc3Qg\n" +
            "Q0EXDTI2MTIxMTA2MTQ1MVoXDTI3MDMxMTA2MTQ1MVowIjAgAgEqFw0yNjEyMTEw\n" +
            "NjE0NTFaMAwwCgYDVR0VBAMKAQEwCgYIKoZIzj0EAwMDSAAwRQIgOdoYldbvZuuF\n" +
            "lFgmblsBNyMJWKejGz0/A0vUzR4uhhUCIQChLWja1Bn+xLogV/s0IXwuaN8epvxo\n" +
            "BpeLq/x2BgvR7Q==\n" +
            "-----END X509 CRL-----"

    const val RSA_PUBLIC_KEY =
        "-----BEGIN PUBLIC KEY-----\n" +
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAwphdk6dGlABuy8YnbOGd\n" +
            "ZxDhO8WWRcoLennTbFBzW2xF2GCYodWPzcrPOH6XQPeKn022NAtERnzox6BzXqbj\n" +
            "9hMzbHq7TJvcSFxyPffP/gwiCEWLxp7X4cUheqX3jgaB5E3OZPlM4DfEwTY3sN8Z\n" +
            "Aua0Q/UZV5fqSorX7r4FOO87+PhLptG4etNVgjPeBF7t0ETQSAx+lfiz2ZWK0XZa\n" +
            "WWdgKPofa4aKyFQarVkgovLdkHygin+5erWkYJ2+Hk3ZmDngHhQjXreU0oFS3tD/\n" +
            "6Y0Sw+1Zvq3dILrIvXxnN/BmQRBElSVUa5c96nhL82kxQ9mIhfxu/9+FbV7TZXZA\n" +
            "HQIDAQAB\n" +
            "-----END PUBLIC KEY-----"

    const val X25519_PRIVATE_KEY =
        "-----BEGIN PRIVATE KEY-----\n" +
            "MC4CAQAwBQYDK2VuBCIEIMiP7kQWSrrsva6JpKeaozuxNXmShNnGDox8EHwk6YtD\n" +
            "-----END PRIVATE KEY-----"

    const val X25519_PEER_PUBLIC_KEY_DER_BASE64 = "MCowBQYDK2VuAyEAODTEcGGw+g4OLfghw+nqD+7aFeMAm82skJT6Dt96C14="

    const val ED25519_PRIVATE_KEY =
        "-----BEGIN PRIVATE KEY-----\n" +
            "MC4CAQAwBQYDK2VwBCIEICg6ZPei2jnweVaGNJobVyDo9CVgTPiuUajMuJnEOODm\n" +
            "-----END PRIVATE KEY-----"

    const val ED25519_PUBLIC_KEY =
        "-----BEGIN PUBLIC KEY-----\n" +
            "MCowBQYDK2VwAyEA1922unkcv4iotEIZD9NztoDiCgGPKVOBiTrZEo6V2ug=\n" +
            "-----END PUBLIC KEY-----"

    const val SIGNED_MESSAGE = "Sign this message"

    const val ED25519_SIGNATURE =
        "OmOdGELuyLQg2bdZP/vX4Vq9fpiHTYPl/cggeRldVatPYFfszD0/PQ1Vy4oR4WOKqWAWUOtF3OKMXOpDWtNKCg=="
}
