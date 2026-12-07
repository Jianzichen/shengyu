package com.tinghe.music;

import android.os.Build;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Provides OEM-specific background playback keep-alive instructions using
 * standard Build.MANUFACTURER / Build.BRAND metadata (zero extra permissions).
 */
final class BackgroundGuide {
    record Guide(String brandLabel, List<String> steps) {}

    private BackgroundGuide() {}

    static Guide forCurrentDevice() {
        return forDevice(Build.MANUFACTURER, Build.BRAND);
    }

    static Guide forDevice(String manufacturer, String brand) {
        String combined = ((manufacturer == null ? "" : manufacturer) + " "
                + (brand == null ? "" : brand)).toLowerCase(Locale.ROOT);

        if (combined.contains("huawei")) {
            return new Guide("华为 / 鸿蒙", Arrays.asList(
                    "设置 → 应用和服务 → 应用启动管理 → 找到「声屿音乐」，关闭自动管理，打开「允许自启动、允许关联启动、允许后台活动」。",
                    "设置 → 应用和服务 → 权限管理 → 右上角菜单 → 特殊访问权限 → 电池优化 → 切换为「所有应用」→ 找到「声屿音乐」设为「不允许」。",
                    "上滑进入最近任务列表，找到「声屿音乐」卡片往下拉一下，确认右上角出现小锁图标。"
            ));
        }
        if (combined.contains("honor")) {
            return new Guide("荣耀 MagicOS", Arrays.asList(
                    "设置 → 应用 → 应用启动管理 → 找到「声屿音乐」，关闭自动管理并打开「允许后台活动」。",
                    "设置 → 电池 → 应用耗电管理 → 找到「声屿音乐」，选择「不受限制」。",
                    "进入最近任务界面，下拉「声屿音乐」卡片为其加锁，防止被一键清理。"
            ));
        }
        if (combined.contains("xiaomi") || combined.contains("redmi") || combined.contains("poco")) {
            return new Guide("小米 / 红米", Arrays.asList(
                    "设置 → 应用设置 → 应用管理 → 找到「声屿音乐」→ 省电策略选择「无限制」。",
                    "在同一页面开启「自启动」权限。",
                    "进入最近任务界面，长按「声屿音乐」卡片点击小锁图标锁定后台。"
            ));
        }
        if (combined.contains("oppo") || combined.contains("oneplus") || combined.contains("realme")) {
            return new Guide("OPPO / 一加 / 真我", Arrays.asList(
                    "设置 → 应用 → 应用管理 → 找到「声屿音乐」→ 耗电管理中开启「允许完全后台行为」与「允许自启动」。",
                    "进入最近任务界面，点击「声屿音乐」卡片右上角菜单选择「锁定」。"
            ));
        }
        if (combined.contains("vivo") || combined.contains("iqoo")) {
            return new Guide("vivo / iQOO", Arrays.asList(
                    "设置 → 电池 → 后台耗电管理 → 找到「声屿音乐」，选择「允许后台高耗电」。",
                    "进入最近任务界面，下拉「声屿音乐」卡片为其加锁。"
            ));
        }
        if (combined.contains("samsung")) {
            return new Guide("三星 One UI", Arrays.asList(
                    "设置 → 应用程序 → 找到「声屿音乐」→ 电池选择「不受限制」。",
                    "设置 → 电池 → 后台使用限制 → 将「声屿音乐」加入「永不休眠的应用程序」。"
            ));
        }
        return new Guide("安卓通用", Arrays.asList(
                "点击下方「前往应用信息」→ 进入「电池 / 耗电管理」→ 选择「不受限制」。",
                "若系统支持最近任务加锁，建议在后台任务列表锁定「声屿音乐」卡片。"
        ));
    }
}
