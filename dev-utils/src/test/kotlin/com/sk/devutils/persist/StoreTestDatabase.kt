package com.sk.devutils.persist

import com.sk.cryptoutils.persist.store.DatabaseBootstrap
import com.sk.cryptoutils.persist.store.DatabaseLocation
import com.sk.cryptoutils.persist.store.StorageDirectory
import java.sql.Connection
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.io.path.createTempDirectory

internal object StoreTestDatabase {

    fun newLocation(): DatabaseLocation =
        StorageDirectory.locationIn(createTempDirectory("dev-utils-store-tests").resolve("store"))

    fun open(location: DatabaseLocation): Connection =
        DatabaseBootstrap(appVersion = "test").open(location).connection

    fun <T> withSession(location: DatabaseLocation, block: (SessionService) -> T): T =
        open(location).use { block(SessionService(it)) }
}

internal class SettableClock(var now: Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
    override fun instant(): Instant = now
}
