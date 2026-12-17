package cc.hyoban.moments.res;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Collections;
import org.jetbrains.compose.resources.LanguageQualifier;
import org.jetbrains.compose.resources.ResourceItem;
import org.jetbrains.compose.resources.StringItem;
import org.jetbrains.compose.resources.plural.PluralCategory;
import org.junit.Test;

public class AndroidPackedStringsTest {
    private static ResourceItem findItem(Iterable<ResourceItem> items, boolean en) {
        for (ResourceItem item : items) {
            if (item.getPath$components_resources_library().contains("/values-en/") == en) {
                return item;
            }
        }
        throw new AssertionError("Missing ResourceItem for en=" + en);
    }

    @Test
    public void resolvesPackedChineseAndEnglishStringsPluralsAndArrays() {
        ResourceItem zhCancelItem = findItem(String0_commonMainKt.getAction_cancel(Res.string.INSTANCE).getItems$components_resources_library(), false);
        ResourceItem enCancelItem = findItem(String0_commonMainKt.getAction_cancel(Res.string.INSTANCE).getItems$components_resources_library(), true);
        StringItem.Value zhCancel = (StringItem.Value) AndroidPackedStrings.getOrNull(zhCancelItem);
        StringItem.Value enCancel = (StringItem.Value) AndroidPackedStrings.getOrNull(enCancelItem);
        assertNotNull(zhCancel);
        assertNotNull(enCancel);
        assertEquals("取消", zhCancel.getText());
        assertEquals("Cancel", enCancel.getText());

        ResourceItem zhMonthsItem = findItem(Array0_commonMainKt.getLunar_months(Res.array.INSTANCE).getItems$components_resources_library(), false);
        StringItem.Array zhMonths = (StringItem.Array) AndroidPackedStrings.getOrNull(zhMonthsItem);
        assertNotNull(zhMonths);
        assertEquals(12, zhMonths.getItems().size());
        assertEquals("正月", zhMonths.getItems().get(0));

        ResourceItem zhDaysItem = findItem(Array0_commonMainKt.getLunar_days(Res.array.INSTANCE).getItems$components_resources_library(), false);
        StringItem.Array zhDays = (StringItem.Array) AndroidPackedStrings.getOrNull(zhDaysItem);
        assertNotNull(zhDays);
        assertEquals(30, zhDays.getItems().size());
        assertEquals("初一", zhDays.getItems().get(0));

        ResourceItem zhPhotosItem = findItem(Plurals0_commonMainKt.getCount_photos(Res.plurals.INSTANCE).getItems$components_resources_library(), false);
        ResourceItem enPhotosItem = findItem(Plurals0_commonMainKt.getCount_photos(Res.plurals.INSTANCE).getItems$components_resources_library(), true);
        StringItem.Plurals zhPhotos = (StringItem.Plurals) AndroidPackedStrings.getOrNull(zhPhotosItem);
        StringItem.Plurals enPhotos = (StringItem.Plurals) AndroidPackedStrings.getOrNull(enPhotosItem);
        assertNotNull(zhPhotos);
        assertNotNull(enPhotos);
        assertTrue(zhPhotos.getItems().containsKey(PluralCategory.OTHER));
        assertTrue(enPhotos.getItems().containsKey(PluralCategory.ONE));
        assertTrue(enPhotos.getItems().containsKey(PluralCategory.OTHER));

        ResourceItem foreign = new ResourceItem(
                Collections.singleton(new LanguageQualifier("en")),
                "composeResources/org.maplibre.compose.generated/values-en/strings.commonMain.cvr",
                10L,
                39L);
        assertNull(AndroidPackedStrings.getOrNull(foreign));
    }
}
