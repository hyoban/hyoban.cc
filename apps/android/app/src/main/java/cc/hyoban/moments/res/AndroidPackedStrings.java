package cc.hyoban.moments.res;

import android.annotation.SuppressLint;
import cc.hyoban.moments.core.Lzma;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import org.jetbrains.compose.resources.ResourceItem;
import org.jetbrains.compose.resources.StringItem;
import org.jetbrains.compose.resources.plural.PluralCategory;

/**
 * Direct UTF-8 lookup table for Here's bilingual Compose resources (`here-strings.bin`), bypassing
 * `.cvr` Base64 assets and `AsyncCache` key formatting on Android while returning identical
 * {@link StringItem} values (`Value`, `Plurals`, and `Array`).
 */
@SuppressLint("UnsafeOptInUsageError")
public final class AndroidPackedStrings {
    private static final String ZH_PATH = "composeResources/cc.hyoban.moments.res/values/strings.commonMain.cvr";
    private static final String EN_PATH = "composeResources/cc.hyoban.moments.res/values-en/strings.commonMain.cvr";
    private static final PluralCategory[] CATEGORIES = PluralCategory.values();

    private AndroidPackedStrings() {}

    public static StringItem getOrNull(ResourceItem item) {
        String path = item.getPath$components_resources_library();
        boolean isEn;
        if (ZH_PATH.equals(path)) {
            isEn = false;
        } else if (EN_PATH.equals(path)) {
            isEn = true;
        } else {
            return null;
        }
        return Holder.INSTANCE.lookup(isEn, (int) item.getOffset$components_resources_library());
    }

    private static final class Holder {
        static final Table INSTANCE = Table.load();
    }

    private static final class Table {
        private final byte[] blob;
        private final int[] zhOffsets;
        private final int[] zhPos;
        private final StringItem[] zhCache;
        private final int[] enOffsets;
        private final int[] enPos;
        private final StringItem[] enCache;

        private Table(
                byte[] blob,
                int[] zhOffsets,
                int[] zhPos,
                int[] enOffsets,
                int[] enPos) {
            this.blob = blob;
            this.zhOffsets = zhOffsets;
            this.zhPos = zhPos;
            this.zhCache = new StringItem[zhOffsets.length];
            this.enOffsets = enOffsets;
            this.enPos = enPos;
            this.enCache = new StringItem[enOffsets.length];
        }

        static Table load() {
            byte[] raw = Lzma.INSTANCE.readResource(AndroidPackedStrings.class, "/here-strings.bin");
            if (raw == null || raw.length == 0) {
                int[] empty = new int[0];
                return new Table(new byte[0], empty, empty, empty, empty);
            }
            int[] cursor = {0};
            int zhCount = readUvar(raw, cursor);
            int[] zhOffsets = readDeltaOffsets(raw, cursor, zhCount);
            int enCount = readUvar(raw, cursor);
            int[] enOffsets = readDeltaOffsets(raw, cursor, enCount);
            int[] zhPos = indexItems(raw, cursor, zhCount);
            int[] enPos = indexItems(raw, cursor, enCount);
            return new Table(raw, zhOffsets, zhPos, enOffsets, enPos);
        }

        private static int[] readDeltaOffsets(byte[] raw, int[] cursor, int count) {
            int[] out = new int[count];
            int acc = 0;
            for (int i = 0; i < count; i++) {
                acc += readUvar(raw, cursor);
                out[i] = acc;
            }
            return out;
        }

        private static int[] indexItems(byte[] raw, int[] cursor, int count) {
            int[] pos = new int[count];
            for (int i = 0; i < count; i++) {
                pos[i] = cursor[0];
                int header = readUvar(raw, cursor);
                int kind = header & 3;
                int n = header >>> 2;
                if (kind == 0) {
                    cursor[0] += n;
                } else if (kind == 1) {
                    for (int j = 0; j < n; j++) {
                        cursor[0]++;
                        int len = readUvar(raw, cursor);
                        cursor[0] += len;
                    }
                } else {
                    for (int j = 0; j < n; j++) {
                        int len = readUvar(raw, cursor);
                        cursor[0] += len;
                    }
                }
            }
            return pos;
        }

        StringItem lookup(boolean isEn, int offset) {
            int[] offsets = isEn ? enOffsets : zhOffsets;
            int idx = Arrays.binarySearch(offsets, offset);
            if (idx < 0) return null;
            StringItem[] cache = isEn ? enCache : zhCache;
            StringItem cached = cache[idx];
            if (cached != null) return cached;
            int[] itemPos = isEn ? enPos : zhPos;
            StringItem decoded = decodeAt(itemPos[idx]);
            cache[idx] = decoded;
            return decoded;
        }

        private StringItem decodeAt(int start) {
            int[] cursor = {start};
            int header = readUvar(blob, cursor);
            int kind = header & 3;
            int n = header >>> 2;
            if (kind == 0) {
                String text = new String(blob, cursor[0], n, StandardCharsets.UTF_8);
                return new StringItem.Value(text);
            }
            if (kind == 1) {
                EnumMap<PluralCategory, String> map = new EnumMap<>(PluralCategory.class);
                for (int i = 0; i < n; i++) {
                    int catIdx = blob[cursor[0]++] & 0xFF;
                    int len = readUvar(blob, cursor);
                    String text = new String(blob, cursor[0], len, StandardCharsets.UTF_8);
                    cursor[0] += len;
                    map.put(CATEGORIES[catIdx], text);
                }
                return new StringItem.Plurals(map);
            }
            List<String> list = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                int len = readUvar(blob, cursor);
                list.add(new String(blob, cursor[0], len, StandardCharsets.UTF_8));
                cursor[0] += len;
            }
            return new StringItem.Array(Collections.unmodifiableList(list));
        }

        private static int readUvar(byte[] buf, int[] cursor) {
            int result = 0;
            int shift = 0;
            int p = cursor[0];
            while (true) {
                int b = buf[p++] & 0xFF;
                result |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) break;
                shift += 7;
            }
            cursor[0] = p;
            return result;
        }
    }
}
