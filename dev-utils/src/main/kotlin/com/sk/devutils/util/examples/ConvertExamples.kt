package com.sk.devutils.util.examples

import com.sk.devutils.util.spi.UtilityExample

internal object ConvertExamples {

    val all: Map<String, List<UtilityExample>> by lazy {
        mapOf(
            examplesOf("image-convert") {
                add(
                    "png-to-jpeg",
                    options = mapOf("targetFormat" to "JPG", "quality" to "85", "resize" to "false"),
                    binaryInput = ExampleImages.png()
                )
                add(
                    "resize-png",
                    options = mapOf(
                        "targetFormat" to "PNG",
                        "resize" to "true",
                        "width" to "48",
                        "height" to "32",
                        "keepAspectRatio" to "true"
                    ),
                    binaryInput = ExampleImages.png()
                )
            },
            examplesOf("image-compress") {
                add(
                    "compress-jpeg",
                    options = mapOf("quality" to "60", "stripMetadata" to "true", "keepOriginal" to "true"),
                    binaryInput = ExampleImages.jpeg()
                )
                add(
                    "compress-png",
                    options = mapOf("stripMetadata" to "false", "keepOriginal" to "true"),
                    binaryInput = ExampleImages.png()
                )
            },
            examplesOf("timestamp") {
                add(
                    "epoch-seconds",
                    "1700000000",
                    options = mapOf("direction" to "timestampToDateTime", "unit" to "seconds", "zone" to "UTC")
                )
                add(
                    "date-to-epoch",
                    "2024-03-15T10:30:00Z",
                    options = mapOf("direction" to "dateTimeToTimestamp", "unit" to "seconds", "zone" to "UTC")
                )
                add(
                    "epoch-milliseconds",
                    "1700000000000",
                    options = mapOf("direction" to "auto", "unit" to "milliseconds", "zone" to "America/New_York")
                )
            }
        )
    }
}
