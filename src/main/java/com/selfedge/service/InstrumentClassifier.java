package com.selfedge.service;

import com.selfedge.entity.AssetClass;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Deterministic, conservative instrument-to-{@link AssetClass} classifier.
 *
 * <p>Only assigns a specific {@link AssetClass} when the symbol matches a high-confidence
 * market convention. Any unrecognized or ambiguous symbol intentionally falls back to
 * {@link AssetClass#OTHER} rather than guessing an incorrect asset class.
 */
public final class InstrumentClassifier {

    private static final Set<String> FIAT_CURRENCIES = Set.of(
            "USD", "EUR", "GBP", "JPY", "CHF", "AUD", "NZD", "CAD",
            "SGD", "HKD", "NOK", "SEK", "DKK", "MXN", "ZAR", "TRY",
            "PLN", "CZK", "HUF", "CNH", "CNY", "INR", "KRW", "BRL"
    );

    private static final Set<String> COMMODITY_SYMBOLS = Set.of(
            "XAUUSD", "XAGUSD", "XPTUSD", "XPDUSD", "XAUEUR", "XAGEUR",
            "XAU", "XAG", "XPT", "XPD",
            "GOLD", "SILVER", "WTI", "BRENT", "USOIL", "UKOIL",
            "CRUDEOIL", "NATGAS", "OIL", "CL", "NG", "HG"
    );

    private static final Set<String> CRYPTO_BASE_TICKERS = Set.of(
            "BTC", "ETH", "SOL", "XRP", "BNB", "ADA", "DOGE", "DOT",
            "MATIC", "POL", "AVAX", "LINK", "LTC", "BCH", "UNI", "ATOM",
            "NEAR", "SHIB", "SUI", "APT", "ARB", "OP", "TRX", "TON",
            "XLM", "ETC", "FIL", "AAVE", "PEPE"
    );

    private static final Set<String> CRYPTO_QUOTE_SUFFIXES = Set.of(
            "USDT", "USDC", "BUSD", "USD", "EUR", "GBP", "JPY", "BTC", "ETH", "DAI"
    );

    private static final Set<String> INDEX_SYMBOLS = Set.of(
            "SPX", "SPX500", "SP500", "US500", "SPY",
            "NDX", "NDX100", "NAS100", "NASDAQ", "US100", "USTEC",
            "DJI", "US30", "WS30", "DOW",
            "RUT", "US2000", "VIX", "DXY",
            "DAX", "GER40", "GER30", "DE40",
            "FTSE", "UK100", "CAC40", "FRA40",
            "NIKKEI", "JP225", "JPN225", "HSI", "HK50",
            "ASX200", "AUS200", "STOXX50E", "EU50",
            "NIFTY", "NIFTY50", "BANKNIFTY", "SENSEX"
    );

    // Curated high-confidence equity tickers (checked strictly after options, futures,
    // commodities, indices, crypto, and forex so none of those are misclassified as STOCK).
    private static final Set<String> COMMON_STOCK_SYMBOLS = Set.of(
            "AAPL", "MSFT", "GOOGL", "GOOG", "AMZN", "NVDA", "META", "TSLA",
            "BRK.B", "BRKB", "JPM", "V", "MA", "UNH", "JNJ", "PG", "HD", "COST",
            "NFLX", "ADBE", "CRM", "ORCL", "INTC", "AMD", "QCOM", "AVGO", "CSCO",
            "IBM", "DIS", "KO", "PEP", "MCD", "NKE", "SBUX", "WMT", "TGT",
            "BA", "CAT", "GE", "GS", "MS", "BAC", "WFC", "C", "BLK", "AXP", "SCHW",
            "PLTR", "SNOW", "UBER", "ABNB", "SHOP", "COIN", "PYPL", "SOFI", "HOOD",
            "RIVN", "LCID", "NIO", "BABA", "TSM", "ASML", "MU", "ARM", "SMCI", "MRVL",
            "INTU", "NOW", "PANW", "CRWD", "DDOG", "NET", "ZS", "TXN", "HON",
            "UPS", "FDX", "XOM", "CVX", "LLY", "ABBV", "MRK", "PFE", "TMO", "ABT",
            "F", "GM", "T", "VZ", "TMUS", "CMCSA", "LMT", "RTX"
    );

    // OCC-style equity option ticker: e.g. AAPL250117C00150000
    private static final Pattern OCC_OPTION_PATTERN =
            Pattern.compile("^[A-Z]{1,6}\\d{6}[CP]\\d{8}$");

    // Continuous futures ticker: e.g. ES1!, NQ1!, CL1!, GC1!
    private static final Pattern CONTINUOUS_FUTURES_PATTERN =
            Pattern.compile("^(?:ES|NQ|YM|RTY|CL|NG|GC|SI|HG|ZB|ZN|ZF|ZT|6E|6B|6J|6A|6C|6S|MES|MNQ|MYM|M2K|MCL|MGC)\\d!$");

    // Dated futures contract: e.g. ESH25, NQZ2026, CLF26, 6EH25, MESU25
    private static final Pattern DATED_FUTURES_PATTERN =
            Pattern.compile("^(?:ES|NQ|YM|RTY|CL|NG|GC|SI|HG|ZB|ZN|ZF|ZT|6E|6B|6J|6A|6C|6S|MES|MNQ|MYM|M2K|MCL|MGC)[FGHJKMNQUVXZ]\\d{1,4}$");

    private InstrumentClassifier() {
    }

    public static AssetClass classify(String rawInstrument) {
        if (rawInstrument == null || rawInstrument.isBlank()) {
            return AssetClass.OTHER;
        }

        String normalized = rawInstrument.trim()
                .toUpperCase(Locale.ROOT)
                .replaceAll("[/\\-_\\s]+", "");

        if (normalized.isEmpty()) {
            return AssetClass.OTHER;
        }

        if (OCC_OPTION_PATTERN.matcher(normalized).matches()) {
            return AssetClass.OPTIONS;
        }

        if (CONTINUOUS_FUTURES_PATTERN.matcher(normalized).matches()
                || DATED_FUTURES_PATTERN.matcher(normalized).matches()) {
            return AssetClass.FUTURES;
        }

        if (COMMODITY_SYMBOLS.contains(normalized)) {
            return AssetClass.COMMODITY;
        }

        if (INDEX_SYMBOLS.contains(normalized)) {
            return AssetClass.INDEX;
        }

        if (isCryptoSymbol(normalized)) {
            return AssetClass.CRYPTO;
        }

        if (isForexPair(normalized)) {
            return AssetClass.FOREX;
        }

        if (COMMON_STOCK_SYMBOLS.contains(normalized)) {
            return AssetClass.STOCK;
        }

        return AssetClass.OTHER;
    }

    private static boolean isForexPair(String symbol) {
        if (symbol.length() != 6) {
            return false;
        }
        String base = symbol.substring(0, 3);
        String quote = symbol.substring(3, 6);
        return !base.equals(quote)
                && FIAT_CURRENCIES.contains(base)
                && FIAT_CURRENCIES.contains(quote);
    }

    private static boolean isCryptoSymbol(String symbol) {
        if (CRYPTO_BASE_TICKERS.contains(symbol)) {
            return true;
        }
        if (symbol.endsWith("USDT") || symbol.endsWith("USDC") || symbol.endsWith("BUSD")) {
            return symbol.length() > 4;
        }
        for (String base : CRYPTO_BASE_TICKERS) {
            if (symbol.startsWith(base) && symbol.length() > base.length()) {
                String quote = symbol.substring(base.length());
                if (CRYPTO_QUOTE_SUFFIXES.contains(quote)) {
                    return true;
                }
            }
        }
        return false;
    }
}
