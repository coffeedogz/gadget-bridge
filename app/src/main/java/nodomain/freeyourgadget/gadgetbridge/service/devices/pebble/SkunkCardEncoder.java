/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.pebble;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import nodomain.freeyourgadget.gadgetbridge.capabilities.loyaltycards.BarcodeFormat;
import nodomain.freeyourgadget.gadgetbridge.capabilities.loyaltycards.LoyaltyCard;
import nodomain.freeyourgadget.gadgetbridge.util.CheckSums;

/**
 * Converts loyalty cards to the card data of the Skunk watch app (github.com/unlobito/skunk).
 * <p>
 * A barcode is a 3-byte header (type, width, height) followed by the pixels, 1 bit per pixel, row by row without
 * row padding, least significant bit first, 1 for black. A linear barcode has a single row, and its height byte is
 * the height that the watch draws it at.
 */
final class SkunkCardEncoder {
    private static final Logger LOG = LoggerFactory.getLogger(SkunkCardEncoder.class);

    static final byte TYPE_MATRIX = 0;
    static final byte TYPE_LINEAR = 1;
    static final int LINEAR_DRAW_HEIGHT = 100;

    static final int HEADER_SIZE = 3;
    /** Pebble stores at most 256 bytes per value. */
    static final int MAX_BARCODE_SIZE = 256;
    static final int MAX_PIXELS = (MAX_BARCODE_SIZE - HEADER_SIZE) * 8;

    // Skunk reads the value into a 32-byte buffer and writes a terminator at the index of the bytes read,
    // so the stored string, terminator included, must stay below 32 bytes.
    static final int MAX_VALUE_BYTES = 30;
    static final int MAX_NAME_BYTES = 63;

    /** 4 KB, the per-app limit stated for SDK 2 (current docs give no figure), less a few values Skunk uses itself. */
    static final int STORAGE_BUDGET = 4096 - 64;
    /** Pebble does not document its overhead per stored value; this is an estimate. */
    private static final int STORAGE_OVERHEAD_PER_VALUE = 8;

    /** Height of the card name bar and of the pager bar of Skunk, which the matrix barcodes must fit between. */
    private static final int SKUNK_BARS_HEIGHT = 22 + 22;
    /** Skunk keeps 1 white pixel around a barcode. */
    private static final int MARGIN = 1;

    private static final Set<BarcodeFormat> MATRIX_FORMATS = EnumSet.of(
            BarcodeFormat.AZTEC,
            BarcodeFormat.DATA_MATRIX,
            BarcodeFormat.PDF_417,
            BarcodeFormat.QR_CODE
    );

    record Screen(int width, int height) {
        /** For a watch of unknown size: only the limits of the Skunk barcode format apply. */
        static final Screen UNLIMITED = new Screen(Integer.MAX_VALUE, Integer.MAX_VALUE);

        static Screen forPlatform(final String platformName) {
            return switch (platformName) {
                case "aplite", "basalt", "diorite", "flint" -> new Screen(144, 168);
                case "chalk" -> new Screen(180, 180);
                case "emery" -> new Screen(200, 228);
                case "gabbro" -> new Screen(260, 260);
                default -> UNLIMITED;
            };
        }
    }

    record Card(String name, String value, byte[] barcode) {
        int storageSize() {
            return barcode.length
                    + name.getBytes(StandardCharsets.UTF_8).length + 1
                    + value.getBytes(StandardCharsets.UTF_8).length + 1
                    + 3 * STORAGE_OVERHEAD_PER_VALUE;
        }
    }

    record Result(List<Card> cards, int skipped) {
        String hash() {
            final StringBuilder sb = new StringBuilder();
            for (final Card card : cards) {
                sb.append(card.name()).append('\0').append(card.value()).append('\0');
                for (final byte b : card.barcode()) {
                    sb.append(String.format("%02x", b));
                }
                sb.append('\n');
            }
            return CheckSums.md5(sb.toString());
        }
    }

    private SkunkCardEncoder() {
    }

    static Result encode(final List<LoyaltyCard> loyaltyCards, final Screen screen) {
        final List<Card> cards = new ArrayList<>();
        int skipped = 0;
        int storageUsed = 0;
        for (final LoyaltyCard loyaltyCard : loyaltyCards) {
            final byte[] barcode = encodeBarcode(loyaltyCard, screen);
            if (barcode == null) {
                skipped++;
                continue;
            }
            final Card card = new Card(
                    truncateUtf8(loyaltyCard.getName() != null ? loyaltyCard.getName() : "", MAX_NAME_BYTES),
                    getDisplayValue(loyaltyCard),
                    barcode
            );
            if (cards.size() == 255 || storageUsed + card.storageSize() > STORAGE_BUDGET) {
                LOG.warn("Card {} does not fit in the storage of Skunk", loyaltyCard.getId());
                skipped++;
                continue;
            }
            storageUsed += card.storageSize();
            cards.add(card);
        }
        return new Result(cards, skipped);
    }

    /**
     * Returns the barcode in the Skunk format, or null if it cannot be encoded or does not fit.
     */
    @Nullable
    static byte[] encodeBarcode(final LoyaltyCard card, final Screen screen) {
        final BarcodeFormat format = card.getBarcodeFormat();
        if (format == null) {
            LOG.warn("Card {} has no barcode format", card.getId());
            return null;
        }
        final String value = getBarcodeValue(card);
        if (value == null || value.isEmpty()) {
            LOG.warn("Card {} has no barcode value", card.getId());
            return null;
        }
        final BitMatrix matrix;
        try {
            final Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.MARGIN, 0);
            if (card.getBarcodeEncodingName() != null) {
                hints.put(EncodeHintType.CHARACTER_SET, card.getBarcodeEncoding().name());
            }
            matrix = new MultiFormatWriter().encode(
                    value,
                    com.google.zxing.BarcodeFormat.valueOf(format.name()),
                    0,
                    0,
                    hints
            );
        } catch (final WriterException | IllegalArgumentException e) {
            LOG.error("Failed to encode the barcode of card {}", card.getId(), e);
            return null;
        }

        final boolean linear = !MATRIX_FORMATS.contains(format);
        final int maxWidth = Math.min(255, screen.width() - 2 * MARGIN);
        final int maxHeight = Math.min(255, screen.height() - SKUNK_BARS_HEIGHT - 2 * MARGIN);
        final int width = matrix.getWidth();
        final int height = linear ? 1 : matrix.getHeight();
        if (width > maxWidth || (!linear && height > maxHeight) || width * height > MAX_PIXELS) {
            LOG.warn("Barcode of card {} is too large for Skunk: {}x{}", card.getId(), width, height);
            return null;
        }
        return pack(matrix, linear);
    }

    static byte[] pack(final BitMatrix matrix, final boolean linear) {
        final int width = matrix.getWidth();
        final int height = linear ? 1 : matrix.getHeight();
        final byte[] data = new byte[HEADER_SIZE + (width * height + 7) / 8];
        data[0] = linear ? TYPE_LINEAR : TYPE_MATRIX;
        data[1] = (byte) width;
        data[2] = (byte) (linear ? LINEAR_DRAW_HEIGHT : height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (matrix.get(x, y)) {
                    final int bit = y * width + x;
                    data[HEADER_SIZE + bit / 8] |= (byte) (1 << (bit % 8));
                }
            }
        }
        return data;
    }

    private static String getBarcodeValue(final LoyaltyCard card) {
        return card.getBarcodeId() != null ? card.getBarcodeId() : card.getCardId();
    }

    /**
     * The value printed under a linear barcode. A value that is too long is left out, not cut, so that nobody types
     * an incomplete number.
     */
    @NonNull
    private static String getDisplayValue(final LoyaltyCard card) {
        final String value = getBarcodeValue(card);
        if (value == null || value.getBytes(StandardCharsets.UTF_8).length > MAX_VALUE_BYTES) {
            return "";
        }
        return value;
    }

    static String truncateUtf8(final String text, final int maxBytes) {
        if (text.getBytes(StandardCharsets.UTF_8).length <= maxBytes) {
            return text;
        }
        final CharsetEncoder encoder = StandardCharsets.UTF_8.newEncoder()
                .onMalformedInput(CodingErrorAction.IGNORE)
                .onUnmappableCharacter(CodingErrorAction.IGNORE);
        final ByteBuffer out = ByteBuffer.allocate(maxBytes);
        encoder.encode(CharBuffer.wrap(text), out, true);
        out.flip();
        return StandardCharsets.UTF_8.decode(out).toString();
    }
}
