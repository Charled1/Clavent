package dev.clavent.invest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * G1 verified ORTA O-12: a new asset was always saved as TRY except crypto, so an XAU (ounce
 * gold, quoted in USD) trade's USD average cost was read as TRY and the P/L was off by the
 * exchange rate. USD-quoted symbols carry USD from creation; everything else stays TRY.
 */
class AssetCurrencyTest {
    @Test fun `crypto and ounce metals are USD, the rest is TRY`() {
        assertEquals("USD", currencyForNewAsset(AssetClass.CRYPTO, "BTC"))
        assertEquals("USD", currencyForNewAsset(AssetClass.COMMODITY, "XAU"))
        assertEquals("USD", currencyForNewAsset(AssetClass.GOLD, "XAU"))
        assertEquals("USD", currencyForNewAsset(AssetClass.COMMODITY, "XAG"))
        assertEquals("USD", currencyForNewAsset(AssetClass.COMMODITY, "xau"))
        assertEquals("TRY", currencyForNewAsset(AssetClass.GOLD, "GRAM"))
        assertEquals("TRY", currencyForNewAsset(AssetClass.GOLD, "CEYREK"))
        assertEquals("TRY", currencyForNewAsset(AssetClass.BIST, "THYAO"))
        assertEquals("TRY", currencyForNewAsset(AssetClass.FUND, "TTE"))
        assertEquals("TRY", currencyForNewAsset(AssetClass.COMMODITY, "USDTRY"))
    }

    @Test fun `addTrade creates new assets through the currency decision`() {
        val src = File("../data/src/main/java/dev/clavent/invest/RoomInvestRepo.kt").readText()
        assertTrue(src.contains("currencyForNewAsset(cls, sym)"))
        assertFalse(src.contains("if (cls == AssetClass.CRYPTO) \"USD\" else \"TRY\""))
    }
}
