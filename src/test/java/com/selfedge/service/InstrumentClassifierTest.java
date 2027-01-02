package com.selfedge.service;

import com.selfedge.entity.AssetClass;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class InstrumentClassifierTest {

    @Test
    void classifiesHighConfidenceInstrumentsAcrossSupportedAssetClasses() {
        assertEquals(AssetClass.FOREX, InstrumentClassifier.classify("EURUSD"));
        assertEquals(AssetClass.FOREX, InstrumentClassifier.classify("eur/usd"));
        assertEquals(AssetClass.FOREX, InstrumentClassifier.classify("GBP-JPY"));

        assertEquals(AssetClass.CRYPTO, InstrumentClassifier.classify("BTCUSD"));
        assertEquals(AssetClass.CRYPTO, InstrumentClassifier.classify("ETHUSDT"));
        assertEquals(AssetClass.CRYPTO, InstrumentClassifier.classify("SOL/USDC"));
        assertEquals(AssetClass.CRYPTO, InstrumentClassifier.classify("BTC"));

        assertEquals(AssetClass.COMMODITY, InstrumentClassifier.classify("XAUUSD"));
        assertEquals(AssetClass.COMMODITY, InstrumentClassifier.classify("xag/usd"));
        assertEquals(AssetClass.COMMODITY, InstrumentClassifier.classify("USOIL"));
        assertEquals(AssetClass.COMMODITY, InstrumentClassifier.classify("GOLD"));

        assertEquals(AssetClass.INDEX, InstrumentClassifier.classify("NAS100"));
        assertEquals(AssetClass.INDEX, InstrumentClassifier.classify("NDX100"));
        assertEquals(AssetClass.INDEX, InstrumentClassifier.classify("ndx100"));
        assertEquals(AssetClass.INDEX, InstrumentClassifier.classify("US30"));
        assertEquals(AssetClass.INDEX, InstrumentClassifier.classify("NIFTY50"));

        assertEquals(AssetClass.FUTURES, InstrumentClassifier.classify("ESH25"));
        assertEquals(AssetClass.FUTURES, InstrumentClassifier.classify("NQ1!"));
        assertEquals(AssetClass.FUTURES, InstrumentClassifier.classify("CLF26"));

        assertEquals(AssetClass.OPTIONS, InstrumentClassifier.classify("AAPL250117C00150000"));

        // Common equity symbols classify as STOCK (case-insensitive)
        assertEquals(AssetClass.STOCK, InstrumentClassifier.classify("AAPL"));
        assertEquals(AssetClass.STOCK, InstrumentClassifier.classify("aapl"));
        assertEquals(AssetClass.STOCK, InstrumentClassifier.classify("MSFT"));
        assertEquals(AssetClass.STOCK, InstrumentClassifier.classify("msft"));
        assertEquals(AssetClass.STOCK, InstrumentClassifier.classify("GOOGL"));
        assertEquals(AssetClass.STOCK, InstrumentClassifier.classify("TSLA"));
        assertEquals(AssetClass.STOCK, InstrumentClassifier.classify("AMZN"));
        assertEquals(AssetClass.STOCK, InstrumentClassifier.classify("NVDA"));
        assertEquals(AssetClass.STOCK, InstrumentClassifier.classify("NvDa"));
        assertEquals(AssetClass.STOCK, InstrumentClassifier.classify("META"));

        // Ensure non-stock classes retain precedence
        assertEquals(AssetClass.INDEX, InstrumentClassifier.classify("SPY"));
        assertEquals(AssetClass.CRYPTO, InstrumentClassifier.classify("OP"));
    }

    @Test
    void fallsBackToOtherForUnresolvedOrAmbiguousInstruments() {
        assertEquals(AssetClass.OTHER, InstrumentClassifier.classify("XYZ123"));
        assertEquals(AssetClass.OTHER, InstrumentClassifier.classify("UNKNOWN"));
        assertEquals(AssetClass.OTHER, InstrumentClassifier.classify("CUSTOM_CFD"));
        assertEquals(AssetClass.OTHER, InstrumentClassifier.classify("USDUSD"));
        assertEquals(AssetClass.OTHER, InstrumentClassifier.classify(""));
        assertEquals(AssetClass.OTHER, InstrumentClassifier.classify("   "));
        assertEquals(AssetClass.OTHER, InstrumentClassifier.classify(null));
    }
}
