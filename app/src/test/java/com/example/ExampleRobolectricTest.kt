package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.scanner.VehiclesMetaParser
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches S18 Car Gallery`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("S18 Car Gallery", appName)
    }

    @Test
    fun `vehicles meta parser extracts model and txd mapping`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <CVehicleModelInfo__InitDataList>
              <InitDatas>
                <Item>
                  <modelName>s18coupe</modelName>
                  <txdName>s18coupe</txdName>
                  <handlingId>S18COUPE</handlingId>
                  <gameName>GT-S18</gameName>
                  <vehicleMakeName>KARIN</vehicleMakeName>
                  <vehicleClass>VC_SPORT</vehicleClass>
                </Item>
              </InitDatas>
            </CVehicleModelInfo__InitDataList>
        """.trimIndent().toByteArray()

        val entries = VehiclesMetaParser.parse(xml)
        assertEquals(1, entries.size)
        assertEquals("s18coupe", entries[0].modelName)
        assertEquals("s18coupe", entries[0].txdName)
        assertEquals("KARIN GT-S18", entries[0].displayTitle())
        assertEquals("Sport", entries[0].readableClass())
    }

    @Test
    fun `vehicles meta parser extracts txdRelationships parent child mapping`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <CVehicleModelInfo__InitDataList>
              <txdRelationships>
                <Item>
                  <parent>vehicles_shared</parent>
                  <child>s18gt</child>
                </Item>
              </txdRelationships>
            </CVehicleModelInfo__InitDataList>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val rels = VehiclesMetaParser.parseTxdRelationships(xml)
        assertEquals("vehicles_shared", rels["s18gt"])
    }
}
