package com.fongmi.android.tv.utils;

public class Github {

    private static final String GITHUB_LATEST = "https://github.com/hjdhnx/easytv/releases/latest/download";
    private static final String GITHUB_RELEASE = "https://github.com/hjdhnx/easytv/releases/download";
    private static final String GITHUB_UPDATE_CHANNEL = GITHUB_RELEASE + "/update-channel";
    // CNB 镜像（workflow sync_cnb 同步）：清单提交在仓库 apk/ 下，APK 在 CNB Release 附件里。
    private static final String CNB_MANIFEST = "https://cnb.cool/fish2035/webhtv-release/-/git/raw/main/apk";
    private static final String CNB_RELEASE = "https://cnb.cool/fish2035/webhtv-release/-/releases/download";
    private static final String GITHUB_API = "https://api.github.com/repos/hjdhnx/easytv/releases/tags";
    private static final String GITHUB_RELEASES_API = "https://api.github.com/repos/hjdhnx/easytv/releases";
    private static final String GITHUB_RELEASE_ASSETS_API = "https://api.github.com/repos/hjdhnx/easytv/releases/assets";

    public static String getChannelAsset(String name) {
        return GITHUB_UPDATE_CHANNEL + "/" + name;
    }

    public static String getCnbMirrorAsset(String name) {
        return CNB_MANIFEST + "/" + name;
    }

    public static String getCnbReleaseAsset(String tag, String name) {
        return CNB_RELEASE + "/" + tag + "/" + name;
    }

    public static String getGithubLatestAsset(String name) {
        return GITHUB_LATEST + "/" + name;
    }

    public static String getGithubReleaseAsset(String tag, String name) {
        return GITHUB_RELEASE + "/" + tag + "/" + name;
    }

    public static String getReleaseApi(String tag) {
        return GITHUB_API + "/" + tag;
    }

    public static String getReleasesApi() {
        return GITHUB_RELEASES_API + "?per_page=20";
    }

    public static String getLatestReleaseApi() {
        return GITHUB_RELEASES_API + "/latest";
    }

    public static String getReleaseAssetApi(long id) {
        return GITHUB_RELEASE_ASSETS_API + "/" + id;
    }
}
