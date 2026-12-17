package com.emvenhance.vendor.pax;

import com.pax.commonlib.application.BaseApplication;
import com.pax.commonlib.currency.CurrencyConverter;
import com.pax.configservice.export.ConfigKeyConstant;
import com.pax.configservice.impl.ConfigInit;
import com.pax.configservice.impl.ConfigParamService;
import com.pax.configservice.impl.EmvParamService;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Locale;

final class PaxSetup {

    private static final String TAG = "PaxSetup";

    private PaxSetup() { }

    static List<String> countries() {
        List<String> countries = new ArrayList<>();
        CurrencyConverter.getSupportedLocaleList(countries);
        return countries;
    }

    static String setCountry(String country) {
        CurrencyConverter.setDefCurrency(country);
        new ConfigParamService().putString(ConfigKeyConstant.EDC_CURRENCY_LIST, country);
        for (Locale locale : CurrencyConverter.getSupportedLocale()) {
            if (locale.getDisplayName(Locale.US).equals(country)) {
                try {
                    return Currency.getInstance(locale).getCurrencyCode();
                } catch (IllegalArgumentException e) {
                    return "?";
                }
            }
        }
        return "?";
    }

    /**
     * In the background: the first-time default parameters (through ConfigInit's gate, which
     * a parameter update waits on), or, once they are in, a warm-up of the parameter cache.
     */
    static void ensureEmvConfigInitialized() {
        if (ConfigInit.isInitialized()) {
            new Thread(() -> new EmvParamService().getCachedEmvParam(), "EmvParamWarmup").start();
            return;
        }
        new Thread(() -> ConfigInit.ensureInitialized("terminal created"), "ConfigInit").start();
    }
}
