package com.emvenhance.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.emvenhance.core.card.EntryMethod;
import com.emvenhance.core.emv.Field55;
import com.emvenhance.core.transaction.TransactionConfig;
import com.emvenhance.core.transaction.TransactionType;
import java.util.Map;
import org.junit.Test;

public class CoreSdkExtensionsTest {

    @Test
    public void bitmaskAllowsThreeReadersAndExcludesManual() {
        int readersOnly = TransactionConfig.MODE_FLAG_MAGNETIC
                | TransactionConfig.MODE_FLAG_CHIP
                | TransactionConfig.MODE_FLAG_CONTACTLESS;
        TransactionConfig config = new TransactionConfig(TransactionType.SALE, 10_000L, EntryMethod.ANY)
                .withAllowedModesMask(readersOnly);

        assertTrue(config.allowsMagstripe());
        assertTrue(config.allowsChip());
        assertTrue(config.allowsContactless());
        assertFalse(config.allowsManual());
        assertFalse(config.isContact());
        assertFalse(config.isContactless());

        TransactionConfig fallback = config.withMode(EntryMethod.MAGNETIC);
        assertEquals(0, fallback.getAllowedModesMask());
        assertTrue(fallback.isMagstripe());
        assertFalse(fallback.allowsChip());
    }

    @Test
    public void field55ReadsDeduplicatedCustomTagsAndPopulatesTagMap() {
        int[] customTags = new int[] {0x9F26, 0x9F27, 0x9F26, 0x5F34};
        Field55 f55 = Field55.read(tag -> {
            if (tag == 0x9F26) {
                return new byte[] {0x01, 0x02};
            }
            if (tag == 0x9F27) {
                return new byte[] {(byte) 0x80};
            }
            return null;
        }, customTags);

        assertFalse(f55.isEmpty());
        assertEquals("9F260201029F270180", f55.hex());
        Map<byte[], byte[]> map = f55.tagValues();
        assertEquals(2, map.size());
        byte[][] keys = map.keySet().toArray(new byte[0][]);
        assertArrayEquals(new byte[] {(byte) 0x9F, 0x26}, keys[0]);
        assertArrayEquals(new byte[] {0x01, 0x02}, map.get(keys[0]));
        assertArrayEquals(new byte[] {(byte) 0x9F, 0x27}, keys[1]);
        assertArrayEquals(new byte[] {(byte) 0x80}, map.get(keys[1]));
    }

    @Test
    public void singleTapIsAFlagOnTheSaleNotAType() {
        TransactionConfig sale = new TransactionConfig(TransactionType.SALE, 1000, EntryMethod.CONTACTLESS);
        assertFalse(sale.isPinOnly());

        TransactionConfig pinOnly = sale.withPinOnly(true);
        assertTrue(pinOnly.isPinOnly());
        assertEquals(TransactionType.SALE, pinOnly.getType());
        // the flag survives the other copies
        assertTrue(pinOnly.withAsyncRequestId("r1").withTagList(new int[] {0x9F26}).isPinOnly());
    }
}
