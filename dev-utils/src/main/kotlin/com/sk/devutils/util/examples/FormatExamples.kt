package com.sk.devutils.util.examples

import com.sk.devutils.util.spi.UtilityExample

internal object FormatExamples {

    private const val STORE_JSON =
        "{\"store\":{\"book\":[{\"title\":\"Dune\",\"price\":9.99},{\"title\":\"Emma\",\"price\":7.5}]," +
            "\"owner\":\"Ada\"}}"

    private const val PERSON_SCHEMA =
        "{\"type\":\"object\",\"required\":[\"name\",\"age\"],\"properties\":" +
            "{\"name\":{\"type\":\"string\"},\"age\":{\"type\":\"integer\",\"minimum\":0}}}"

    private const val ORDERS_XML =
        "<orders><order id=\"1\"><item>Pen</item><qty>2</qty></order><order id=\"2\"><item>Ink</item><qty>1</qty></order></orders>"

    private const val ORDERS_XSD =
        "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\">" +
            "<xs:element name=\"orders\"><xs:complexType><xs:sequence>" +
            "<xs:element name=\"order\" maxOccurs=\"unbounded\"><xs:complexType><xs:sequence>" +
            "<xs:element name=\"item\" type=\"xs:string\"/><xs:element name=\"qty\" type=\"xs:integer\"/>" +
            "</xs:sequence><xs:attribute name=\"id\" type=\"xs:integer\"/></xs:complexType></xs:element>" +
            "</xs:sequence></xs:complexType></xs:element></xs:schema>"

    val all: Map<String, List<UtilityExample>> = mapOf(
        examplesOf("json-format") {
            add(
                "pretty-print",
                "{\"name\":\"Dev Utils\",\"version\":\"1.0\",\"tags\":[\"json\",\"format\"],\"nested\":{\"b\":2,\"a\":1}}",
                options = mapOf("mode" to "PRETTY", "indentStyle" to "SPACES", "indentWidth" to "2", "sortKeys" to "false")
            )
            add(
                "jsonpath-titles",
                STORE_JSON,
                options = mapOf("mode" to "JSONPATH", "jsonPath" to "$.store.book[*].title")
            )
            add("generate-paths", STORE_JSON, options = mapOf("mode" to "GENERATE_PATHS"))
            add("generate-schema", STORE_JSON, options = mapOf("mode" to "GENERATE_SCHEMA"))
            add(
                "validate-against-schema",
                "{\"name\":\"Ada\",\"age\":36}",
                PERSON_SCHEMA,
                mapOf("mode" to "VALIDATE_SCHEMA")
            )
            add("minify", "{\n  \"a\": 1,\n  \"b\": [1, 2, 3]\n}", options = mapOf("mode" to "MINIFY"))
        },
        examplesOf("xml-format") {
            add("format-orders", ORDERS_XML, options = mapOf("mode" to "FORMAT", "indentStyle" to "SPACES", "indentWidth" to "2"))
            add("minify-orders", "<orders>\n  <order id=\"1\">\n    <item>Pen</item>\n  </order>\n</orders>", options = mapOf("mode" to "MINIFY"))
            add("xpath-orders", ORDERS_XML, options = mapOf("mode" to "XPATH", "xpath" to "//order/item", "xpathResult" to "NODES"))
            add("element-paths", ORDERS_XML, options = mapOf("mode" to "PATHS"))
            add("generate-xsd", ORDERS_XML, options = mapOf("mode" to "XSD"))
        },
        examplesOf("sql-format") {
            add(
                "format-select",
                "select u.id,u.name,count(o.id) as orders from users u left join orders o on o.user_id=u.id " +
                    "where u.active=1 group by u.id,u.name order by orders desc",
                options = mapOf("dialect" to "ANSI", "keywordCase" to "UPPER", "indentStyle" to "SPACES", "indentWidth" to "2")
            )
        },
        examplesOf("json-yaml") {
            add(
                "json-to-yaml",
                "{\"service\":\"api\",\"replicas\":3,\"ports\":[80,443],\"env\":{\"MODE\":\"prod\"}}",
                options = mapOf("direction" to "JSON_TO_YAML")
            )
            add(
                "yaml-to-json",
                "service: api\nreplicas: 3\nports:\n  - 80\n  - 443\nenv:\n  MODE: prod\n",
                options = mapOf("direction" to "YAML_TO_JSON", "jsonIndent" to "2")
            )
            add(
                "json-to-toml",
                "{\"service\":\"api\",\"ports\":[80,443],\"settings\":{\"enabled\":true}}",
                options = mapOf("direction" to "JSON_TO_TOML")
            )
            add(
                "toml-to-yaml",
                "service = \"api\"\nports = [80, 443]\n[settings]\nenabled = true\n",
                options = mapOf("direction" to "TOML_TO_YAML")
            )
            add("json-to-xml", "{\"service\":\"api\",\"ports\":[80,443]}", options = mapOf("direction" to "JSON_TO_XML"))
        },
        examplesOf("yaml-validate") {
            add(
                "validate-with-schema",
                "name: Dev Utils\nversion: 1\ntags:\n  - yaml\n  - validate\n",
                "{\"type\":\"object\",\"required\":[\"name\"],\"properties\":{\"name\":{\"type\":\"string\"},\"version\":{\"type\":\"integer\"}}}"
            )
            add("multi-document", "a: 1\n---\nb: 2\n---\nc: [1, 2, 3]\n")
        },
        examplesOf("xml-validate") {
            add("well-formed", ORDERS_XML, options = mapOf("mode" to "WELL_FORMED"))
            add("against-xsd", ORDERS_XML, ORDERS_XSD, mapOf("mode" to "XSD"))
        }
    )
}
