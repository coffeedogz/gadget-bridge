package nodomain.freeyourgadget.gadgetbridge.service.devices.pebble;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.zxing.common.BitMatrix;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.capabilities.loyaltycards.BarcodeFormat;
import nodomain.freeyourgadget.gadgetbridge.capabilities.loyaltycards.LoyaltyCard;

public class SkunkCardEncoderTest {
    private static final SkunkCardEncoder.Screen RECTANGULAR = SkunkCardEncoder.Screen.forPlatform("aplite");
    private static final SkunkCardEncoder.Screen EMERY = SkunkCardEncoder.Screen.forPlatform("emery");

    private static LoyaltyCard card(final String name, final String code, final BarcodeFormat format) {
        return new LoyaltyCard(1, name, "", null, null, null, code, null, format, null, null, false, false, 0);
    }

    @Test
    public void packsPixelsRowByRowLeastSignificantBitFirst() {
        // 3x3 matrix, set pixels at bit indexes 0, 4, 8 (the diagonal)
        final BitMatrix matrix = new BitMatrix(3, 3);
        matrix.set(0, 0);
        matrix.set(1, 1);
        matrix.set(2, 2);

        final byte[] data = SkunkCardEncoder.pack(matrix, false);

        assertArrayEquals(new byte[]{0, 3, 3, (byte) 0b00010001, 0b00000001}, data);
    }

    @Test
    public void linearBarcodeHasOneRowAndDrawHeight() {
        final byte[] data = SkunkCardEncoder.encodeBarcode(card("Shop", "4006381333931", BarcodeFormat.EAN_13), RECTANGULAR);

        assertNotNull(data);
        assertEquals(SkunkCardEncoder.TYPE_LINEAR, data[0]);
        assertEquals(95, data[1] & 0xff);
        assertEquals(SkunkCardEncoder.LINEAR_DRAW_HEIGHT, data[2] & 0xff);
        assertEquals(SkunkCardEncoder.HEADER_SIZE + (95 + 7) / 8, data.length);
        // EAN-13 starts with the guard bars 101
        assertEquals(0b101, data[3] & 0b111);
    }

    @Test
    public void matrixBarcodeKeepsWidthAndHeight() {
        final byte[] data = SkunkCardEncoder.encodeBarcode(card("Shop", "1234567890123", BarcodeFormat.QR_CODE), RECTANGULAR);

        assertNotNull(data);
        assertEquals(SkunkCardEncoder.TYPE_MATRIX, data[0]);
        assertEquals(21, data[1] & 0xff);
        assertEquals(21, data[2] & 0xff);
        assertEquals(SkunkCardEncoder.HEADER_SIZE + (21 * 21 + 7) / 8, data.length);
    }

    @Test
    public void skipsBarcodesThatDoNotFit() {
        // Code 128 of 21 characters is 266 modules wide, more than a width byte holds
        assertNull(SkunkCardEncoder.encodeBarcode(card("Shop", "ABCDEFGHIJKLMNOPQRSTU", BarcodeFormat.CODE_128), EMERY));
        // A QR code for this text is 49x49 modules; 41x41 is the largest that fits in 253 bytes of pixels
        assertNull(SkunkCardEncoder.encodeBarcode(card("Shop", "x".repeat(200), BarcodeFormat.QR_CODE), EMERY));
        // PDF417 rows are 4 pixels high, so even short codes exceed the pixel limit
        assertNull(SkunkCardEncoder.encodeBarcode(card("Shop", "1234567890123", BarcodeFormat.PDF_417), EMERY));
    }

    @Test
    public void linearWidthLimitDependsOnScreen() {
        // Code 128 of 12 letters is 167 modules wide: wider than 144 pixels, narrower than 200
        final LoyaltyCard card = card("Shop", "ABCDEFGHIJKL", BarcodeFormat.CODE_128);

        assertNull(SkunkCardEncoder.encodeBarcode(card, RECTANGULAR));
        final byte[] data = SkunkCardEncoder.encodeBarcode(card, EMERY);
        assertNotNull(data);
        assertEquals(167, data[1] & 0xff);
    }

    @Test
    public void unknownScreenKeepsOnlyFormatLimits() {
        // Code 128 of 19 digits is 156 modules wide, of 21 letters 266 modules
        final byte[] data = SkunkCardEncoder.encodeBarcode(card("Shop", "1234567890123456789", BarcodeFormat.CODE_128), SkunkCardEncoder.Screen.UNLIMITED);
        assertNotNull(data);
        assertEquals(156, data[1] & 0xff);
        assertNull(SkunkCardEncoder.encodeBarcode(card("Shop", "ABCDEFGHIJKLMNOPQRSTU", BarcodeFormat.CODE_128), SkunkCardEncoder.Screen.UNLIMITED));
        assertNull(SkunkCardEncoder.encodeBarcode(card("Shop", "x".repeat(200), BarcodeFormat.QR_CODE), SkunkCardEncoder.Screen.UNLIMITED));
    }

    @Test
    public void allBarcodeFormatsEncode() {
        final String[][] samples = {
                {"AZTEC", "1234567890123"},
                {"CODE_39", "ABC123"},
                {"CODE_93", "ABC123"},
                {"CODE_128", "1234567890123"},
                {"CODABAR", "A12345B"},
                {"DATA_MATRIX", "1234567890123"},
                {"EAN_8", "96385074"},
                {"EAN_13", "4006381333931"},
                {"ITF", "12345678901231"},
                {"QR_CODE", "1234567890123"},
                {"UPC_A", "036000291452"},
                {"UPC_E", "04252614"},
        };
        for (final String[] sample : samples) {
            final LoyaltyCard card = card("Shop", sample[1], BarcodeFormat.valueOf(sample[0]));
            assertNotNull(sample[0], SkunkCardEncoder.encodeBarcode(card, RECTANGULAR));
        }
    }

    @Test
    public void leavesOutLongValueAndTruncatesName() {
        final String longCode = "1".repeat(SkunkCardEncoder.MAX_VALUE_BYTES + 1);
        final String longName = "é".repeat(40); // 80 bytes in UTF-8

        final SkunkCardEncoder.Result result = SkunkCardEncoder.encode(
                Collections.singletonList(card(longName, longCode, BarcodeFormat.QR_CODE)),
                RECTANGULAR
        );

        assertEquals(1, result.cards().size());
        final SkunkCardEncoder.Card encoded = result.cards().get(0);
        assertEquals("", encoded.value());
        assertEquals("é".repeat(31), encoded.name());
        assertTrue(encoded.name().getBytes(StandardCharsets.UTF_8).length <= SkunkCardEncoder.MAX_NAME_BYTES);
    }


    @Test
    public void skipsCardsWithoutFormatOrBeyondStorage() {
        final List<LoyaltyCard> cards = new ArrayList<>();
        cards.add(card("No format", "123", null));
        for (int i = 0; i < 40; i++) {
            cards.add(card("Card " + i, "https://example.com/card/" + i + "/abcdefghijklmnopqrstuvwxyz", BarcodeFormat.QR_CODE));
        }

        final SkunkCardEncoder.Result result = SkunkCardEncoder.encode(cards, RECTANGULAR);

        int storage = 0;
        for (final SkunkCardEncoder.Card card : result.cards()) {
            storage += card.storageSize();
        }
        assertTrue(storage <= SkunkCardEncoder.STORAGE_BUDGET);
        assertTrue(result.cards().size() < 40);
        assertEquals(cards.size(), result.cards().size() + result.skipped());
        assertEquals("Card 0", result.cards().get(0).name());
    }

    @Test
    public void skipsCardsWithoutBarcodeValue() {
        final List<LoyaltyCard> cards = new ArrayList<>();
        cards.add(card("No value", null, BarcodeFormat.QR_CODE));
        cards.add(card("Empty value", "", BarcodeFormat.CODE_128));
        cards.add(card("Shop", "4006381333931", BarcodeFormat.EAN_13));

        final SkunkCardEncoder.Result result = SkunkCardEncoder.encode(cards, RECTANGULAR);

        assertEquals(2, result.skipped());
        assertEquals(1, result.cards().size());
        assertEquals("Shop", result.cards().get(0).name());
    }

}
