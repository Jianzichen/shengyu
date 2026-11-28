package com.tinghe.music;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class BackgroundGuideTest {

    @Test
    public void matchesMajorAndroidManufacturers() {
        BackgroundGuide.Guide huawei = BackgroundGuide.forDevice("HUAWEI", "HUAWEI");
        assertEquals("华为 / 鸿蒙", huawei.brandLabel());
        assertEquals(3, huawei.steps().size());
        assertTrue(huawei.steps().get(0).contains("应用启动管理"));

        assertEquals("荣耀 MagicOS", BackgroundGuide.forDevice("HONOR", "HONOR").brandLabel());
        assertEquals("小米 / 红米", BackgroundGuide.forDevice("Xiaomi", "Redmi").brandLabel());
        assertEquals("OPPO / 一加 / 真我", BackgroundGuide.forDevice("OnePlus", "OnePlus").brandLabel());
        assertEquals("vivo / iQOO", BackgroundGuide.forDevice("vivo", "iQOO").brandLabel());
        assertEquals("三星 One UI", BackgroundGuide.forDevice("samsung", "samsung").brandLabel());
        assertEquals("安卓通用", BackgroundGuide.forDevice("Google", "Pixel").brandLabel());
    }
}
