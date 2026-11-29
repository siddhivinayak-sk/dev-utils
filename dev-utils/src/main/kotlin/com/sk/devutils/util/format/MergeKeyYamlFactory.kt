package com.sk.devutils.util.format
import tools.jackson.core.ObjectReadContext
import tools.jackson.core.io.IOContext
import tools.jackson.dataformat.yaml.UTF8Reader
import tools.jackson.dataformat.yaml.YAMLFactory
import tools.jackson.dataformat.yaml.YAMLFactoryBuilder
import tools.jackson.dataformat.yaml.YAMLParser
import java.io.CharArrayReader
import java.io.InputStream
import java.io.Reader
internal class MergeKeyYamlFactory(source: YAMLFactory) : YAMLFactory(source) {
    override fun rebuild(): YAMLFactoryBuilder = Builder(this)
    override fun copy(): MergeKeyYamlFactory = MergeKeyYamlFactory(this)
    override fun readResolve(): Any = MergeKeyYamlFactory(this)
    override fun _createParser(readCtxt: ObjectReadContext, ioCtxt: IOContext, input: InputStream): YAMLParser {
        val features = readCtxt.getStreamReadFeatures(_streamReadFeatures)
        val reader = _createReader(input, null, ioCtxt, features)
        return parser(readCtxt, ioCtxt, features, reader, reader is UTF8Reader)
    }
    override fun _createParser(readCtxt: ObjectReadContext, ioCtxt: IOContext, reader: Reader): YAMLParser =
        parser(readCtxt, ioCtxt, readCtxt.getStreamReadFeatures(_streamReadFeatures), reader, false)
    override fun _createParser(
        readCtxt: ObjectReadContext,
        ioCtxt: IOContext,
        data: CharArray,
        offset: Int,
        len: Int,
        recyclable: Boolean
    ): YAMLParser {
        val features = readCtxt.getStreamReadFeatures(_streamReadFeatures)
        return parser(readCtxt, ioCtxt, features, CharArrayReader(data, offset, len), true)
    }
    override fun _createParser(readCtxt: ObjectReadContext, ioCtxt: IOContext, data: ByteArray, offset: Int, len: Int): YAMLParser {
        val features = readCtxt.getStreamReadFeatures(_streamReadFeatures)
        return parser(readCtxt, ioCtxt, features, _createReader(data, offset, len, null, ioCtxt), true)
    }
    private fun parser(
        readCtxt: ObjectReadContext,
        ioCtxt: IOContext,
        streamFeatures: Int,
        reader: Reader,
        ownsReader: Boolean
    ): YAMLParser = MergeKeyYamlParser(
        readCtxt,
        ioCtxt,
        _getBufferRecycler(),
        streamFeatures,
        readCtxt.getFormatReadFeatures(_formatReadFeatures),
        _loadSettings,
        reader,
        ownsReader
    )
    private class Builder(base: MergeKeyYamlFactory) : YAMLFactoryBuilder(base) {
        override fun build(): YAMLFactory = MergeKeyYamlFactory(super.build())
    }
}
