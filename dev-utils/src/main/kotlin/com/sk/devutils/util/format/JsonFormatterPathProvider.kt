package com.sk.devutils.util.format

import com.jayway.jsonpath.InvalidJsonException
import com.jayway.jsonpath.spi.json.AbstractJsonProvider
import java.io.InputStream
import java.nio.charset.Charset
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper

internal class JsonFormatterPathProvider(private val mapper: ObjectMapper) : AbstractJsonProvider() {
    override fun parse(json: String): Any? =
        try {
            mapper.readValue(json, Any::class.java)
        } catch (invalid: JacksonException) {
            throw InvalidJsonException(invalid)
        }

    override fun parse(jsonStream: InputStream, charset: String): Any? =
        try {
            jsonStream.reader(Charset.forName(charset)).use { mapper.readValue(it, Any::class.java) }
        } catch (invalid: JacksonException) {
            throw InvalidJsonException(invalid)
        }

    override fun toJson(obj: Any?): String = mapper.writeValueAsString(obj)

    override fun createArray(): Any = ArrayList<Any?>()

    override fun createMap(): Any = LinkedHashMap<String, Any?>()
}
