package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.TmdbSourceDetail;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityDetailTvBinding;
import com.fongmi.android.tv.impl.SiteListener;
import com.fongmi.android.tv.service.TmdbHeroArtwork;
import com.fongmi.android.tv.service.TmdbMatcher;
import com.fongmi.android.tv.service.TmdbService;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.dialog.tv.SiteDialogTv;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.TmdbProxy;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TV 独立详情页：对齐 CatTV DetailActivity 的信息层级与交互。
 *
 * <p>背景策略：有横版剧照时全屏铺底；否则按标题异步匹配 TMDB，仍无剧照时把站点/TMDB 海报
 * 清晰铺满全屏并叠加右上清晰海报卡片。有可播放片源时再叠加静音循环预览视频。</p>
 *
 * <p>作为 TV 侧统一的点播详情入口，需保留各来源的上下文（mark/wallPic/搜索词/聚合来源/历史续播），
 * 点「播放」时按原语义分发回 {@link VideoActivity} 或 {@link HistoryResumeCoordinator}。</p>
 */
public class DetailActivityTv extends BaseActivity implements SiteListener<Site> {

    private static final Pattern SCORE_PATTERN = Pattern.compile("([0-9](?:\\.[0-9])?)\\s*分");

    private ActivityDetailTvBinding mBinding;
    private String mKey;
    private String mId;
    private String mName;
    private String mPic;
    private String mWallPic;
    private String mContent;
    private String mMark;
    private String mKeyword;
    private String mHistoryKey;
    private boolean mCollect;
    private boolean mFromHistory;
    private Vod mVod;
    private ExoPlayer mPreviewPlayer;
    private int mGeneration;
    private int mHeroGeneration;
    private boolean mPosterFallback = true;
    private String mSiteContent = "";
    private String mTmdbBackdrop = "";
    private String mTmdbLogo = "";
    private String mTmdbOverview = "";
    private String mDetailLogoToken = "";
    private String mDetailBackdropToken = "";

    public static void start(Activity activity, String key, String id, String name, String pic) {
        start(activity, key, id, name, pic, null, null, null, false);
    }

    /** 带来源上下文的入口：搜索词/聚合标记/wallPic 在点「播放」时原样传回播放页。 */
    public static void start(Activity activity, String key, String id, String name, String pic,
                             String mark, String wallPic, String keyword, boolean collect) {
        Intent intent = baseIntent(activity, key, id, name, pic);
        intent.putExtra("mark", mark);
        intent.putExtra("wallPic", wallPic);
        intent.putExtra("keyword", keyword);
        intent.putExtra("collect", collect);
        activity.startActivity(intent);
    }

    /** 历史记录入口：详情页展示，点「播放」仍走 {@link HistoryResumeCoordinator} 的完整续播分流。 */
    public static void startFromHistory(Activity activity, History history) {
        Intent intent = baseIntent(activity, history.getSiteKey(), history.getVodId(), history.getVodName(), history.getVodPic());
        intent.putExtra("wallPic", history.getWallPic());
        intent.putExtra("fromHistory", true);
        intent.putExtra("historyKey", history.getKey());
        activity.startActivity(intent);
    }

    private static Intent baseIntent(Activity activity, String key, String id, String name, String pic) {
        Intent intent = new Intent(activity, DetailActivityTv.class);
        intent.putExtra("key", key);
        intent.putExtra("id", id);
        intent.putExtra("name", name);
        intent.putExtra("pic", pic);
        return intent;
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityDetailTvBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        Intent intent = getIntent();
        mKey = intent.getStringExtra("key");
        mId = intent.getStringExtra("id");
        mName = intent.getStringExtra("name");
        mPic = intent.getStringExtra("pic");
        mMark = intent.getStringExtra("mark");
        mWallPic = intent.getStringExtra("wallPic");
        mKeyword = intent.getStringExtra("keyword");
        mCollect = intent.getBooleanExtra("collect", false);
        mFromHistory = intent.getBooleanExtra("fromHistory", false);
        mHistoryKey = intent.getStringExtra("historyKey");
        mBinding.detailName.setText(mName);
        Site site = VodConfig.get().getSite(mKey);
        mBinding.detailSite.setText(TextUtils.isEmpty(site.getName()) ? getString(com.fongmi.android.tv.R.string.play_change) : site.getName());
        if (mFromHistory) {
            mBinding.detailSite.setVisibility(View.GONE);
            mBinding.detailPlay.setNextFocusDownId(mBinding.detailKeep.getId());
        }
        mBinding.detailPlay.requestFocus();
        if (TextUtils.isEmpty(mWallPic)) applyHeroImage(mName, mPic, false);
        else applyHeroImage(mName, mWallPic, true);
        resolveHeroTmdbBackdrop();
        loadDetail();
    }

    @Override
    protected void initEvent() {
        mBinding.detailPlay.setOnClickListener(view -> onPlay());
        mBinding.detailSite.setOnClickListener(view -> SiteDialogTv.create().show(this));
        mBinding.detailRoute.setOnClickListener(view -> onRoute());
        mBinding.detailKeep.setOnClickListener(view -> onKeep());
        checkKeepImg();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && mBinding != null) {
            finish();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    /** 异步拉取站点详情，补齐年份/集数/类型/简介/线路与评分。 */
    private void loadDetail() {
        if (TextUtils.isEmpty(mKey) || TextUtils.isEmpty(mId)) return;
        int generation = ++mGeneration;
        mBinding.detailLoading.setVisibility(View.VISIBLE);
        Task.execute(() -> {
            Vod[] holder = new Vod[1];
            try {
                Result result = SiteApi.detailContent(mKey, mId, false);
                if (result != null && !result.getList().isEmpty()) holder[0] = result.getList().get(0);
            } catch (Throwable ignored) {
            }
            if (isFinishing() || isDestroyed() || generation != mGeneration) return;
            App.post(() -> {
                if (isFinishing() || isDestroyed() || generation != mGeneration) return;
                mBinding.detailLoading.setVisibility(View.GONE);
                if (holder[0] != null) setDetail(holder[0]);
            });
        });
    }

    private void setDetail(Vod vod) {
        mVod = vod;
        boolean nameChanged = false;
        if (!TextUtils.isEmpty(vod.getName()) && !TextUtils.equals(mName, vod.getName())) {
            mName = vod.getName();
            mBinding.detailName.setText(mName);
            nameChanged = true;
            if (!TextUtils.isEmpty(mTmdbLogo)) applyTitleLogo(mName, mTmdbLogo);
        }
        TmdbConfig config = TmdbConfig.effectiveCurrent();
        TmdbSourceDetail tmdb = vod.getTmdb() == null ? null : vod.getTmdb().getDetail();
        TmdbHeroArtwork.Info embedded = tmdb == null ? null : TmdbHeroArtwork.fromEmbedded(tmdb, config);
        if (embedded != null && (!TextUtils.isEmpty(embedded.backdropUrl) || !TextUtils.isEmpty(embedded.logoUrl) || !TextUtils.isEmpty(embedded.overview))) {
            applyTmdbInfo(embedded, false);
        }
        if (!TextUtils.isEmpty(vod.getPic())) mPic = vod.getPic();
        if (TextUtils.isEmpty(mTmdbBackdrop) && mPosterFallback && !TextUtils.isEmpty(mPic)) {
            applyHeroImage(mName, mPic, false);
        }
        mSiteContent = vod.getContent() == null ? "" : vod.getContent();
        if (!TextUtils.isEmpty(mTmdbOverview)) {
            mContent = mTmdbOverview;
            mBinding.detailDesc.setText(mContent);
            mBinding.detailDesc.setVisibility(View.VISIBLE);
        } else if (!TextUtils.isEmpty(mSiteContent)) {
            mContent = mSiteContent;
            mBinding.detailDesc.setText(mContent);
            mBinding.detailDesc.setVisibility(View.VISIBLE);
        }
        List<String> meta = new ArrayList<>();
        if (!TextUtils.isEmpty(vod.getYear())) meta.add(vod.getYear());
        if (!TextUtils.isEmpty(vod.getRemarks())) meta.add(vod.getRemarks().replace("分分", "分"));
        if (!TextUtils.isEmpty(vod.getTypeName())) meta.add(vod.getTypeName());
        if (!TextUtils.isEmpty(vod.getArea())) meta.add(vod.getArea());
        mBinding.detailMeta.setText(TextUtils.join(" · ", meta));
        mBinding.detailMeta.setVisibility(meta.isEmpty() ? View.GONE : View.VISIBLE);
        String score = extractScore(vod.getRemarks());
        if (!TextUtils.isEmpty(score)) {
            mBinding.detailDoubanGroup.setVisibility(View.VISIBLE);
            mBinding.detailDoubanScore.setText(score);
        }
        List<Flag> flags = vod.getFlags();
        if (flags != null && !flags.isEmpty()) {
            mBinding.detailRoute.setText(flags.get(0).getFlag());
            mBinding.detailRoute.setVisibility(View.VISIBLE);
        } else {
            mBinding.detailRoute.setVisibility(View.GONE);
        }
        if (nameChanged && (embedded == null || TextUtils.isEmpty(embedded.backdropUrl) || TextUtils.isEmpty(embedded.logoUrl) || TextUtils.isEmpty(embedded.overview))) {
            resolveHeroTmdbBackdrop();
        }
        startPreview();
    }

    /** 对齐 CatTV 详情页：静音循环播放首集片段作为动态背景，取址或起播失败则保留静态背景。 */
    private void startPreview() {
        if (mPreviewPlayer != null || !isTv() || mVod == null) return;
        List<Flag> flags = mVod.getFlags();
        if (flags == null || flags.isEmpty()) return;
        String flag = flags.get(0).getFlag();
        String episode = flags.get(0).getEpisodes().isEmpty() ? "" : flags.get(0).getEpisodes().get(0).getUrl();
        if (TextUtils.isEmpty(flag) || TextUtils.isEmpty(episode)) return;
        String key = mKey;
        int generation = mGeneration;
        Task.execute(() -> {
            final PreviewSource source = new PreviewSource();
            try {
                Result result = SiteApi.playerContentIsolated(key, flag, episode);
                if (result != null) {
                    source.url = TextUtils.isEmpty(result.getPlayUrl()) ? result.getUrl().v() : result.getPlayUrl();
                    source.headers.putAll(result.getHeader());
                }
            } catch (Throwable ignored) {
            }
            if (TextUtils.isEmpty(source.url) || isFinishing() || isDestroyed() || generation != mGeneration) return;
            App.post(() -> {
                if (mPreviewPlayer != null || isFinishing() || isDestroyed() || generation != mGeneration) return;
                try {
                    DefaultHttpDataSource.Factory dataSourceFactory = new DefaultHttpDataSource.Factory()
                            .setDefaultRequestProperties(source.headers);
                    ExoPlayer player = new ExoPlayer.Builder(this)
                            .setMediaSourceFactory(new DefaultMediaSourceFactory(dataSourceFactory))
                            .build();
                    player.setVolume(0f);
                    player.setRepeatMode(Player.REPEAT_MODE_ALL);
                    mPreviewPlayer = player;
                    mBinding.detailPreview.setPlayer(player);
                    player.addListener(new Player.Listener() {
                        @Override
                        public void onPlaybackStateChanged(int playbackState) {
                            if (playbackState == Player.STATE_READY && mBinding != null) {
                                mBinding.detailPreview.setVisibility(View.VISIBLE);
                            }
                        }
                    });
                    player.setMediaItem(MediaItem.fromUri(source.url));
                    player.prepare();
                    player.play();
                } catch (Throwable ignored) {
                    releasePreview();
                }
            });
        });
    }

    private void releasePreview() {
        if (mBinding != null) {
            mBinding.detailPreview.setVisibility(View.GONE);
            mBinding.detailPreview.setPlayer(null);
        }
        if (mPreviewPlayer != null) {
            mPreviewPlayer.release();
            mPreviewPlayer = null;
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mPreviewPlayer != null) mPreviewPlayer.pause();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (mPreviewPlayer != null) mPreviewPlayer.play();
    }

    @Override
    protected void onDestroy() {
        ++mGeneration;
        ++mHeroGeneration;
        if (mBinding != null) ImgUtil.cancelLogo(mBinding.detailLogo);
        releasePreview();
        super.onDestroy();
    }

    private static String extractScore(String remarks) {
        if (TextUtils.isEmpty(remarks)) return "";
        Matcher matcher = SCORE_PATTERN.matcher(remarks);
        if (!matcher.find()) return "";
        String value = matcher.group(1);
        try {
            double score = Double.parseDouble(value);
            return score > 0 && score <= 10 ? String.format(Locale.US, "%.1f", score) : "";
        } catch (NumberFormatException e) {
            return "";
        }
    }

    /** 有横版剧照原画时清晰全屏铺底；否则海报铺底并叠加右上清晰卡片，原画失败也回退到该形态。 */
    private void applyHeroImage(String name, String url, boolean tmdbBackdrop) {
        if (mBinding == null) return;
        if (tmdbBackdrop) {
            // 原画加载期间先用海报铺底 + 右上卡片占位，成功后淡入原画并隐藏压暗/卡片
            mPosterFallback = !TextUtils.isEmpty(mPic);
            syncDetailFallbackVisibility();
            if (!TextUtils.isEmpty(mPic)) {
                ImgUtil.loadCrisp(mPic, mBinding.detailBackdrop, null, null);
                ImgUtil.loadCrisp(mPic, mBinding.detailPoster, null, null);
            }
            mBinding.detailBackdropOriginal.animate().cancel();
            mBinding.detailBackdropOriginal.setAlpha(0f);
            if (TextUtils.isEmpty(url)) {
                mDetailBackdropToken = "";
                return;
            }
            final String token = "tmdb|" + name + "|" + url;
            mDetailBackdropToken = token;
            ImgUtil.loadCrisp(url, mBinding.detailBackdropOriginal, () -> {
                if (mBinding == null || !TextUtils.equals(token, mDetailBackdropToken)) return;
                mBinding.detailBackdropOriginal.animate().alpha(1f).setDuration(260).start();
                mPosterFallback = false;
                syncDetailFallbackVisibility();
            }, () -> {
                if (mBinding == null || !TextUtils.equals(token, mDetailBackdropToken)) return;
                mBinding.detailBackdropOriginal.setAlpha(0f);
                mPosterFallback = !TextUtils.isEmpty(mPic);
                syncDetailFallbackVisibility();
                if (!TextUtils.isEmpty(mPic)) {
                    ImgUtil.loadCrisp(mPic, mBinding.detailBackdrop, null, null);
                    ImgUtil.loadCrisp(mPic, mBinding.detailPoster, null, null);
                }
            });
            return;
        }
        mDetailBackdropToken = "";
        mPosterFallback = true;
        mBinding.detailBackdropOriginal.animate().cancel();
        mBinding.detailBackdropOriginal.setAlpha(0f);
        syncDetailFallbackVisibility();
        if (TextUtils.isEmpty(url)) {
            mBinding.detailBackdrop.setImageDrawable(null);
            return;
        }
        ImgUtil.loadCrisp(url, mBinding.detailBackdrop, null, null);
        ImgUtil.loadCrisp(url, mBinding.detailPoster, null, null);
    }

    private void syncDetailFallbackVisibility() {
        if (mBinding == null) return;
        mBinding.detailPosterFrame.setVisibility(mPosterFallback ? View.VISIBLE : View.GONE);
        mBinding.detailDim.setVisibility(mPosterFallback ? View.VISIBLE : View.GONE);
    }

    /** TMDB 标题 PNG 替换文字剧名；加载失败保持文字标题。 */
    private void applyTitleLogo(String name, String logoUrl) {
        if (mBinding == null) return;
        mTmdbLogo = logoUrl == null ? "" : logoUrl;
        if (TextUtils.isEmpty(mTmdbLogo)) {
            mDetailLogoToken = "";
            ImgUtil.cancelLogo(mBinding.detailLogo);
            mBinding.detailLogo.setImageDrawable(null);
            mBinding.detailLogo.setVisibility(View.GONE);
            mBinding.detailName.setVisibility(View.VISIBLE);
            return;
        }
        final String token = name + "|" + mTmdbLogo;
        mDetailLogoToken = token;
        mBinding.detailLogo.setVisibility(View.GONE);
        mBinding.detailName.setVisibility(View.VISIBLE);
        ImgUtil.loadLogo(mTmdbLogo, mBinding.detailLogo, () -> {
            if (mBinding == null || !TextUtils.equals(token, mDetailLogoToken)) return;
            mBinding.detailLogo.setVisibility(View.VISIBLE);
            mBinding.detailName.setVisibility(View.GONE);
        }, () -> {
            if (mBinding == null || !TextUtils.equals(token, mDetailLogoToken)) return;
            mBinding.detailLogo.setVisibility(View.GONE);
            mBinding.detailName.setVisibility(View.VISIBLE);
        });
    }

    /** 应用 TMDB 刮削素材：原画剧照、标题 PNG、TMDB 简介（优先于站点简介）。 */
    private void applyTmdbInfo(TmdbHeroArtwork.Info info, boolean applyScore) {
        if (mBinding == null || info == null) return;
        if (!TextUtils.isEmpty(info.backdropUrl)) {
            mTmdbBackdrop = info.backdropUrl;
            mWallPic = info.backdropUrl;
            applyHeroImage(mName, info.backdropUrl, true);
        }
        if (!TextUtils.isEmpty(info.logoUrl)) {
            applyTitleLogo(mName, info.logoUrl);
        }
        if (!TextUtils.isEmpty(info.overview)) {
            mTmdbOverview = info.overview;
            mContent = info.overview;
            mBinding.detailDesc.setText(info.overview);
            mBinding.detailDesc.setVisibility(View.VISIBLE);
        }
        if (applyScore && info.rating > 0) {
            mBinding.detailDoubanGroup.setVisibility(View.VISIBLE);
            mBinding.detailDoubanScore.setText(String.format(Locale.US, "%.1f", info.rating));
        }
    }

    /** 站点未内嵌 TMDB 素材时，按标题异步匹配原画剧照、标题 logo 与 TMDB 简介。 */
    private void resolveHeroTmdbBackdrop() {
        if (TextUtils.isEmpty(mName)) return;
        TmdbConfig config = TmdbConfig.effectiveCurrent();
        if (!config.isReady()) return;
        String name = mName;
        Vod seed = mVod;
        int generation = ++mHeroGeneration;
        Task.execute(() -> {
            TmdbHeroArtwork.Info info;
            try {
                info = TmdbHeroArtwork.resolve(new TmdbService(), config, name, seed);
            } catch (Throwable ignored) {
                info = null;
            }
            if (info == null || info.isEmpty() || isFinishing() || isDestroyed() || generation != mHeroGeneration) return;
            final TmdbHeroArtwork.Info result = info;
            App.post(() -> {
                if (isFinishing() || isDestroyed() || generation != mHeroGeneration) return;
                if (!TextUtils.equals(name, mName)) return;
                applyTmdbInfo(result, true);
            });
        });
    }

    private void onPlay() {
        releasePreview();
        if (mFromHistory && !TextUtils.isEmpty(mHistoryKey)) {
            History history = History.find(mHistoryKey);
            if (history != null) {
                HistoryResumeCoordinator.open(this, history);
                return;
            }
        }
        if (mCollect) {
            VideoActivity.collect(this, mKey, mId, mName, mPic, mWallPic, mKeyword);
            return;
        }
        VideoActivity.start(this, mKey, mId, mName, mPic, mMark, false, false, mWallPic, mContent);
    }

    private void onKeep() {
        String key = mKey + com.fongmi.android.tv.db.AppDatabase.SYMBOL + mId;
        Keep keep = Keep.find(key);
        if (keep != null) {
            keep.delete();
            Notify.show(com.fongmi.android.tv.R.string.keep_del);
        } else {
            Keep item = new Keep();
            item.setKey(key);
            item.setVodName(mName);
            item.setVodPic(mPic);
            item.setSiteName(VodConfig.get().getSite(mKey).getName());
            item.setCreateTime(System.currentTimeMillis());
            item.save(VodConfig.getCid());
            Notify.show(com.fongmi.android.tv.R.string.keep_add);
        }
        checkKeepImg();
    }

    private void checkKeepImg() {
        String key = mKey + com.fongmi.android.tv.db.AppDatabase.SYMBOL + mId;
        boolean kept = Keep.find(key) != null;
        Drawable icon = ResUtil.getDrawable(kept ? com.fongmi.android.tv.R.drawable.ic_detail_keep_on : com.fongmi.android.tv.R.drawable.ic_detail_keep_off);
        mBinding.detailKeep.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
    }

    private void onRoute() {
        List<Flag> flags = mVod == null ? null : mVod.getFlags();
        if (flags == null || flags.isEmpty()) return;
        String[] names = new String[flags.size()];
        for (int i = 0; i < flags.size(); i++) names[i] = flags.get(i).getFlag();
        int selected = 0;
        String current = mBinding.detailRoute.getText().toString();
        for (int i = 0; i < names.length; i++) if (TextUtils.equals(names[i], current)) selected = i;
        new MaterialAlertDialogBuilder(this)
                .setTitle(com.fongmi.android.tv.R.string.detail_line_episode)
                .setSingleChoiceItems(names, selected, (dialog, which) -> {
                    mBinding.detailRoute.setText(names[which]);
                    dialog.dismiss();
                })
                .show();
    }

    @Override
    public void setSite(Site item) {
        // 历史续播绑定原源，切站会丢失进度语义；此入口不提供站点切换。
        if (mFromHistory || item == null || TextUtils.equals(item.getKey(), mKey)) return;
        String keyword = mName;
        Site target = item;
        int generation = ++mGeneration;
        Task.execute(() -> {
            Vod[] holder = new Vod[1];
            try {
                Result result = SiteApi.searchContent(target, keyword, true, "1");
                if (result != null && !result.getList().isEmpty()) holder[0] = result.getList().get(0);
            } catch (Throwable ignored) {
            }
            if (isFinishing() || isDestroyed() || generation != mGeneration) return;
            App.post(() -> {
                if (isFinishing() || isDestroyed() || generation != mGeneration) return;
                Vod found = holder[0];
                if (found == null) {
                    Notify.show(com.fongmi.android.tv.R.string.history_source_not_found);
                    return;
                }
                DetailActivityTv.start(this, target.getKey(), found.getId(), found.getName(), found.getPic(),
                        mMark, null, mKeyword, mCollect);
                finish();
            });
        });
    }

    private static class PreviewSource {
        private String url = "";
        private final java.util.Map<String, String> headers = new java.util.HashMap<>();
    }
}
