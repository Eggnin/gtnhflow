package com.gtnhflow.platform.runtime;

import java.text.MessageFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.gtnhflow.api.publicapi.service.I18nService;

/**
 * Pure-Java localization service implementing {@link I18nService} with instance-scoped locale
 * bundles and safe fallback formatting (zero static mutable state, zero business vocabulary).
 */
public final class RuntimeI18nService implements I18nService {

    public static final String DEFAULT_LOCALE = "zh_CN";
    public static final String FALLBACK_LOCALE = "en_US";

    private String activeLocale;
    private final Map<String, Map<String, String>> bundles = new LinkedHashMap<String, Map<String, String>>();

    public RuntimeI18nService() {
        this(DEFAULT_LOCALE);
    }

    public RuntimeI18nService(String initialLocale) {
        this.activeLocale = requireNonBlank(initialLocale, "initialLocale");
        registerBuiltInDefaults();
    }

    public void setActiveLocale(String locale) {
        this.activeLocale = requireNonBlank(locale, "locale");
    }

    public void registerBundle(String locale, Map<String, String> entries) {
        String cleanLocale = requireNonBlank(locale, "locale");
        Objects.requireNonNull(entries, "entries");
        Map<String, String> target = bundles.get(cleanLocale);
        if (target == null) {
            target = new LinkedHashMap<String, String>();
            bundles.put(cleanLocale, target);
        }
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            target.put(
                requireNonBlank(entry.getKey(), "i18n key"),
                Objects.requireNonNull(entry.getValue(), "i18n value"));
        }
    }

    public void registerMessage(String locale, String key, String template) {
        String cleanLocale = requireNonBlank(locale, "locale");
        String cleanKey = requireNonBlank(key, "key");
        Objects.requireNonNull(template, "template");
        Map<String, String> target = bundles.get(cleanLocale);
        if (target == null) {
            target = new LinkedHashMap<String, String>();
            bundles.put(cleanLocale, target);
        }
        target.put(cleanKey, template);
    }

    @Override
    public String activeLocale() {
        return activeLocale;
    }

    @Override
    public String translate(String key, Object... args) {
        if (key == null || key.trim().isEmpty()) {
            return "";
        }
        String template = resolveTemplate(key);
        if (template == null) {
            return key;
        }
        if (args == null || args.length == 0) {
            return template;
        }
        try {
            return MessageFormat.format(template, args);
        } catch (IllegalArgumentException ignored) {
            return template;
        }
    }

    @Override
    public boolean hasKey(String key) {
        if (key == null || key.trim().isEmpty()) {
            return false;
        }
        return resolveTemplate(key) != null;
    }

    private String resolveTemplate(String key) {
        Map<String, String> active = bundles.get(activeLocale);
        if (active != null && active.containsKey(key)) {
            return active.get(key);
        }
        Map<String, String> fallback = bundles.get(FALLBACK_LOCALE);
        if (fallback != null && fallback.containsKey(key)) {
            return fallback.get(key);
        }
        Map<String, String> defaultBundle = bundles.get(DEFAULT_LOCALE);
        if (defaultBundle != null && defaultBundle.containsKey(key)) {
            return defaultBundle.get(key);
        }
        return null;
    }

    private void registerBuiltInDefaults() {
        Map<String, String> zh = new LinkedHashMap<String, String>();
        zh.put("gtnhflow.gate.G01", "会话、代次与急停校验");
        zh.put("gtnhflow.gate.G02", "诊断健康、插件注册与空间授权校验");
        zh.put("gtnhflow.gate.G03", "资源锁与未决限制校验");
        zh.put("gtnhflow.gate.G04", "世界感知证据时效校验");
        zh.put("gtnhflow.gate.G05", "插件只读规则校验");
        zh.put("gtnhflow.gate.G06", "物理可行性与探测配额校验");
        zh.put("gtnhflow.gate.G07", "主线程最终复核与许可签发");
        zh.put("gtnhflow.reason.EMERGENCY_STOPPED", "已触发急停，拒绝新动作");
        zh.put("gtnhflow.reason.PLAYER_TAKEOVER", "玩家已手动接管控制权");
        zh.put("gtnhflow.reason.SESSION_STALE", "会话已失效，请重新同步");
        zh.put("gtnhflow.reason.TASK_REVOKED", "任务代次已废止");
        zh.put("gtnhflow.reason.DIAGNOSTICS_DEGRADED", "黑匣子诊断降级或预算不足，暂停接纳新动作");
        zh.put("gtnhflow.reason.ACCESS_DENIED", "目标区域或动作未获玩家授权");
        zh.put("gtnhflow.reason.RESOURCE_BUSY", "目标资源组已被其他任务占用");
        zh.put("gtnhflow.reason.UNRESOLVED_EFFECT", "目标资源存在未决限制，需核对后解除");
        bundles.put(DEFAULT_LOCALE, zh);

        Map<String, String> en = new LinkedHashMap<String, String>();
        en.put("gtnhflow.gate.G01", "Session, generation, and emergency-stop check");
        en.put("gtnhflow.gate.G02", "Diagnostics health, registration, and access check");
        en.put("gtnhflow.gate.G03", "Resource lock and unresolved restriction check");
        en.put("gtnhflow.gate.G04", "World evidence freshness and validity check");
        en.put("gtnhflow.gate.G05", "Plugin read-only rule check");
        en.put("gtnhflow.gate.G06", "Physical feasibility and probe quota check");
        en.put("gtnhflow.gate.G07", "Main-thread final check and permit issuance");
        en.put("gtnhflow.reason.EMERGENCY_STOPPED", "Emergency stop is active");
        en.put("gtnhflow.reason.PLAYER_TAKEOVER", "Player manual takeover is active");
        en.put("gtnhflow.reason.SESSION_STALE", "Runtime session is stale");
        en.put("gtnhflow.reason.TASK_REVOKED", "Task generation has been revoked");
        en.put("gtnhflow.reason.DIAGNOSTICS_DEGRADED", "Diagnostics pipeline degraded; new actions blocked");
        en.put("gtnhflow.reason.ACCESS_DENIED", "Spatial access denied for target");
        en.put("gtnhflow.reason.RESOURCE_BUSY", "Target resource group is currently locked");
        en.put("gtnhflow.reason.UNRESOLVED_EFFECT", "Resource has an active unresolved restriction");
        bundles.put(FALLBACK_LOCALE, en);
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }
}
