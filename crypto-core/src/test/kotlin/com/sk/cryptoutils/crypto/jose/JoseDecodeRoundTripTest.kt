package com.sk.cryptoutils.crypto.jose

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class JoseDecodeRoundTripTest {

    private val decoder = JoseDecoder()

    @ParameterizedTest(name = "{0}")
    @MethodSource("roundTripCases")
    fun decodeThenEncodeReproducesToken(case: JoseRoundTripCase) {
        val result = decoder.decode(case.token)
        val success = assertInstanceOf(JoseDecodeResult.Success::class.java, result, case.label)
        assertEquals(case.expectedKind, success.decoding.kind, case.label)
        assertEquals(case.token, decoder.reEncode(success.decoding), case.label)
    }

    data class JoseRoundTripCase(
        val label: String,
        val token: String,
        val expectedKind: JoseKind
    ) {
        override fun toString(): String = label
    }

    companion object {

        private const val SIGNED_JWT =
            "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9." +
                "eyJzdWIiOiIxMjM0NTY3ODkwIiwibmFtZSI6IkpvaG4gRG9lIiwiaWF0IjoxNTE2MjM5MDIyfQ." +
                "SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"

        private const val UNSECURED_JWT =
            "eyJhbGciOiJub25lIn0." +
                "eyJpc3MiOiJqb2UiLCJleHAiOjEzMDA4MTkzODAsImh0dHA6Ly9leGFtcGxlLmNvbS9pc19yb290Ijp0cnVlfQ."

        private const val SIGNED_JWS =
            "eyJ0eXAiOiJKV1QiLA0KICJhbGciOiJIUzI1NiJ9." +
                "eyJpc3MiOiJqb2UiLA0KICJleHAiOjEzMDA4MTkzODAsDQogImh0dHA6Ly9leGFtcGxlLmNvbS9pc19yb290Ijp0cnVlfQ." +
                "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"

        private const val COMPACT_JWE =
            "eyJhbGciOiJSU0EtT0FFUCIsImVuYyI6IkEyNTZHQ00ifQ." +
                "OKOawDo13gRp2ojaHV7LFpZcgV7T6DVZKTyKOMTYUmKoTCVJRgckCL9kiMT03JGe" +
                "ipsEdY3mx_etLbbWSrFr05kLzcSr4qKAq7YN7e9jwQRb23nfa6c9d-StnImGyFDb" +
                "Sv04uVuxIp5Zms1gNxKKK2Da14B8S4rzVRltdYwam_lDp5XnZAYpQdb76FdIKLaV" +
                "mqgfwX7XWRxv2322i-vDxRfqNzo_tETKzpVLzfiwQyeyPGLBIO56YJ7eObdv0je8" +
                "1860ppamavo35UgoRdbYaBcoh9QcfylQr66oc6vFWXRcZ_ZT2LawVCWTIy3brGPi" +
                "6UklfCpIMfIjf7iGdXKHzg." +
                "48V1_ALb6US04U3b." +
                "5eym8TW_c8SuK0ltJ3rpYIzOeDQz7TALvtu6UG9oMo4vpzs9tX_EFShS8iB7j6ji" +
                "SdiwkIr3ajwQzaBtQD_A." +
                "XFBoMYUZodetZdvTiFvSkQ"

        @JvmStatic
        fun roundTripCases(): List<JoseRoundTripCase> = listOf(
            JoseRoundTripCase("signed JWT compact", SIGNED_JWT, JoseKind.JWS),
            JoseRoundTripCase("unsecured JWT compact", UNSECURED_JWT, JoseKind.UNSECURED_JWT),
            JoseRoundTripCase("JWS compact", SIGNED_JWS, JoseKind.JWS),
            JoseRoundTripCase("JWE compact", COMPACT_JWE, JoseKind.JWE)
        )
    }
}
