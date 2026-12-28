package com.fongmi.android.tv.device;

import android.app.UiModeManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;

/**
 * 设备形态策略：把「当前是 TV 还是触屏」以及由此派生的交互范式收敛到一个抽象后面；
 * 同时承载 ADR-0003 的判定本体（全仓唯一读系统能力的地方，主方案 §4.8.2）。
 *
 * <p>存在意义：迁移期把散落的 {@code Util.isLeanback()} 调用点改为依赖本接口，
 * 从而在单包化（TV/触屏合包）之后可以按运行时信息判定，而不是按编译期 flavor 常量。
 *
 * <p><b>判定依据</b>固定为 ADR-0003 的三维谓词：
 * <ul>
 *   <li><b>形态</b>：{@code FEATURE_LEANBACK} 或 {@code UI_MODE_TYPE_TELEVISION} 任一为真 → {@link DeviceMode#TV}；</li>
 *   <li><b>尺寸</b>：其余设备按 {@code smallestScreenWidthDp >= 600} 分 {@link DeviceMode#TABLET} / {@link DeviceMode#PHONE}；</li>
 *   <li><b>朝向</b>：<b>不参与</b>判定。手机横屏看视频是常态，按朝向判定会把触屏用户推进
 *       遥控器焦点体系（{@code VerticalGridView} 默认不响应触摸滚动）。</li>
 * </ul>
 *
 * <p><b>判定与缓存分离。</b>本接口的静态方法只做判定，不做缓存；缓存属于实现方
 * （{@link RuntimeDeviceModePolicy}）。谓词的那一半（布尔入参）刻意不碰 Android，
 * 以便穷举验证每一条边界。
 */
public interface DeviceModePolicy {

    /** 平板/大屏阈值：与 {@link #isWideScreen(Context)} 共用同一个数，避免两套口径。 */
    int WIDE_SCREEN_DP = 600;

    /**
     * 手动形态覆盖（设置页「设备形态」，P0-5）：自动判定靠系统信号必然有判错的设备
     * （不声明触摸特性的触屏设备被 noTouch 误判 TV 等），snapshot 靠用户选装
     * leanback/mobile 包人工纠正，单包化后须补回等价开关。存默认 SharedPreferences
     * （与 Prefers 同一文件，本模块不依赖 catvod 故直读），写入侧在 app 的 Setting；
     * 判定进程内缓存，改值重启生效。
     */
    String OVERRIDE_KEY = "device_mode_override";
    int OVERRIDE_AUTO = 0;
    int OVERRIDE_TV = 1;
    int OVERRIDE_PHONE = 2;

    /** 读手动覆盖值；无覆盖或读不到（测试/早期进程）一律回落自动判定。 */
    static int override(Context context) {
        if (context == null) return OVERRIDE_AUTO;
        try {
            SharedPreferences prefs = context.getSharedPreferences(
                    context.getPackageName() + "_preferences", Context.MODE_PRIVATE);
            int value = prefs.getInt(OVERRIDE_KEY, OVERRIDE_AUTO);
            return value == OVERRIDE_TV || value == OVERRIDE_PHONE ? value : OVERRIDE_AUTO;
        } catch (Exception e) {
            return OVERRIDE_AUTO;
        }
    }

    /**
     * 从系统能力解析设备形态。
     *
     * <p>{@code null} 上下文回落到 {@link DeviceMode#PHONE}，调用方不要据此缓存。
     */
    static DeviceMode resolve(Context context) {
        if (context == null) return DeviceMode.PHONE;
        try {
            return resolveInternal(context);
        } catch (Throwable e) {
            // 形态判定在 attachBaseContext 最早期执行，厂商 ROM 的 PackageManager /
            // UiModeManager / SharedPreferences 异常绝不能拖垮进程；回落手机形态，
            // 用户仍可在设置里手动覆盖形态。
            return DeviceMode.PHONE;
        }
    }

    private static DeviceMode resolveInternal(Context context) {
        Configuration config = null;
        try {
            config = context.getResources().getConfiguration();
        } catch (Throwable ignored) {
        }
        int swdp = config != null ? config.smallestScreenWidthDp : 0;
        // 手动覆盖优先于系统信号；覆盖为手机时仍按尺寸分平板/手机。
        int override = override(context);
        if (override == OVERRIDE_TV) return DeviceMode.TV;
        if (override == OVERRIDE_PHONE) {
            return swdp >= WIDE_SCREEN_DP ? DeviceMode.TABLET : DeviceMode.PHONE;
        }
        // TV uiMode 首选读 Configuration：个别厂商 ROM 在 attachBaseContext 早期
        // 调 UiModeManager.getCurrentModeType() 会在系统内部对空 Context 调
        // getDisplayId() 空指针（1.0.3 用户真机日志），且崩溃页同路径二次崩。
        // 配置里的 uiMode type 位与 getCurrentModeType() 同源，读它绕开该 ROM 缺陷；
        // 配置未标 TV 时再单独兜底问一次 UiModeManager，异常只丢这一个信号。
        boolean tvUiMode = config != null
                && (config.uiMode & Configuration.UI_MODE_TYPE_MASK)
                == Configuration.UI_MODE_TYPE_TELEVISION;
        if (!tvUiMode) {
            try {
                UiModeManager uiMode = context.getSystemService(UiModeManager.class);
                tvUiMode = uiMode != null
                        && uiMode.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
            } catch (Throwable ignored) {
                tvUiMode = false;
            }
        }
        PackageManager pm = null;
        try {
            pm = context.getPackageManager();
        } catch (Throwable ignored) {
        }
        boolean leanback = Boolean.TRUE.equals(hasFeature(pm, PackageManager.FEATURE_LEANBACK));
        // 无触摸能力是 Android 官方推荐的「非触屏设备」识别方式（电视/盒子普遍不声明
        // touchscreen；只有真正带触摸的形态才会声明 touchscreen 或 faketouch）。
        // 国内定制机顶盒常见缺陷：既没声明 FEATURE_LEANBACK、uiMode 也停在 TYPE_NORMAL
        // （CM311-1A YST 实测 characteristics=mbx,nosdcard、uiMode=0x11），只靠前两个信号
        // 会被误判成 PHONE。可穿戴单独排除，避免手表被算作 TV。
        // pm 拿不到时 noTouch 不成立：宁可按手机形态启动，也不能把触屏设备误判 TV。
        boolean noTouch = pm != null
                && Boolean.FALSE.equals(hasFeature(pm, PackageManager.FEATURE_TOUCHSCREEN))
                && Boolean.FALSE.equals(hasFeature(pm, PackageManager.FEATURE_FAKETOUCH))
                && Boolean.FALSE.equals(hasFeature(pm, PackageManager.FEATURE_WATCH));
        return resolve(tvUiMode, leanback, noTouch, swdp);
    }

    /** 单个系统信号查询隔离：厂商 ROM 异常只丢该信号，不连累其余判定。 */
    private static Boolean hasFeature(PackageManager pm, String feature) {
        if (pm == null) return null;
        try {
            return pm.hasSystemFeature(feature);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * TV 形态覆写 uiMode type 位为 TELEVISION（保留 night 位），使 -television 资源
     * 限定符与代码判定一致（P0-2）：国产盒子 uiMode=normal 靠 noTouch 进 TV 代码，
     * 不覆写就拿到手机版主题/布局/焦点 selector。locale/density/fontScale 随拷贝
     * 原样带过，语言/AutoSize 包装在调用方叠加；非 TV 与已是 TELEVISION 原样返回。
     * 调用点：App 与 BaseActivity 的 attachBaseContext 及不走 BaseActivity 的页面；
     * 配置变化重建时 attachBaseContext 再次走到，覆写随之重做。
     */
    static Context wrapTelevisionUiMode(Context context) {
        if (context == null) return null;
        try {
            if (resolve(context) != DeviceMode.TV) return context;
            Configuration config = context.getResources().getConfiguration();
            if ((config.uiMode & Configuration.UI_MODE_TYPE_MASK)
                    == Configuration.UI_MODE_TYPE_TELEVISION) return context;
            Configuration wrapped = new Configuration(config);
            wrapped.uiMode = (config.uiMode & ~Configuration.UI_MODE_TYPE_MASK)
                    | Configuration.UI_MODE_TYPE_TELEVISION;
            return context.createConfigurationContext(wrapped);
        } catch (Throwable e) {
            // 个别盒子 ROM 对 createConfigurationContext 改 uiMode 有怪癖时，
            // 宁可拿手机版资源启动，也不能在 attachBaseContext 阶段闪退。
            return context;
        }
    }

    /**
     * 判定谓词本体：纯函数，不碰 Android。
     *
     * <p>单独拆出来是为了让 ADR-0003 的每条边界都能被穷举验证——{@code PackageManager} 的
     * Robolectric 影子在 compileSdk 37 下无法编译（其 {@code ShadowPackageManager} 仍引用
     * 已移除的 {@code android.hardware.fingerprint.FingerprintManager}），直接读系统能力
     * 的那一半只能靠 {@code UiModeManager} 覆盖。
     *
     * <p>{@code orientation} 刻意不在参数里：朝向不参与形态判定。
     *
     * <p>保留三参重载（等价于 {@code noTouch = false}）是为了让既有边界测试不因新增信号而重写；
     * 真实判定一律走 {@link #resolve(Context)} 的四参路径。
     */
    static DeviceMode resolve(boolean tvUiMode, boolean leanback, int smallestScreenWidthDp) {
        return resolve(tvUiMode, leanback, false, smallestScreenWidthDp);
    }

    /**
     * 四参判定本体。任一「电视信号」成立即 {@link DeviceMode#TV}：
     * {@code tvUiMode}（系统声明 TELEVISION）、{@code leanback}（声明 LEANBACK 特性）、
     * {@code noTouch}（无触摸能力，排除可穿戴——该排除已在 {@link #resolve(Context)} 完成）。
     */
    static DeviceMode resolve(boolean tvUiMode, boolean leanback, boolean noTouch, int smallestScreenWidthDp) {
        if (tvUiMode || leanback || noTouch) return DeviceMode.TV;
        return smallestScreenWidthDp >= WIDE_SCREEN_DP ? DeviceMode.TABLET : DeviceMode.PHONE;
    }

    /** {@code smallestScreenWidthDp >= 600}；与形态判定正交（TV 亦可能为 true）。 */
    static boolean isWideScreenContext(Context context) {
        return context != null
                && context.getResources().getConfiguration().smallestScreenWidthDp >= WIDE_SCREEN_DP;
    }

    DeviceMode mode();

    default boolean isTv() {
        return mode() == DeviceMode.TV;
    }

    default boolean isPhone() {
        return mode() == DeviceMode.PHONE;
    }

    default boolean isTablet() {
        return mode() == DeviceMode.TABLET;
    }

    /** true = TV 交互范式：D-pad / requestFocus / androidx.leanback 控件。 */
    boolean wantsFocusNavigation();

    /** true = 触屏交互范式：RecyclerView / NestedScrollView 滚动。 */
    boolean wantsTouchScroll();

    /** 窗口尺寸等级：smallestScreenWidthDp >= 600。与设备形态正交，TV 亦可能为 true。 */
    boolean isWideScreen(Context context);

    /**
     * 过渡期唯一取用入口。
     *
     * <p>这是 ADR-0006（禁止静态服务定位器）的临时例外：4.2–4.3 期间调用点无法一次性
     * 改为构造注入，故保留此入口；4.4 调用点全部注入后必须删除本方法。
     */
    static DeviceModePolicy current() {
        return Holder.POLICY;
    }

    /**
     * 延迟初始化持有者：类加载时只做一次实例化，接口静态方法则不触碰任何 Android 类。
     *
     * <p>4.6-c6 已删除 {@code mode} flavor 维度，所以这里固定走运行期判定；
     * 原先按 {@code -PdeviceMode=runtime|flavor} 二选一的分支连同 {@code FlavorDeviceModePolicy}
     * 一起删除了——编译期常量所代表的「本包是 TV 还是手机」这个概念已经不存在。
     */
    final class Holder {
        private static final DeviceModePolicy POLICY = new RuntimeDeviceModePolicy();

        private Holder() {
        }
    }

    /**
     * 供仍以「leanback」/「mobile」字符串做判断的历史调用点使用的名字。
     *
     * <p>删除 {@code BuildConfig.FLAVOR_mode} 后，这些调用点需要一个等价的运行期字符串：
     * TV → {@code "leanback"}，其余 → {@code "mobile"}，与原来两个 flavor 的取值逐字相同。
     *
     * @deprecated 新代码直接用 {@link #isTv()}；本方法只为迁移期保留字符串语义。
     */
    @Deprecated
    default String flavorName() {
        return isTv() ? "leanback" : "mobile";
    }
}
