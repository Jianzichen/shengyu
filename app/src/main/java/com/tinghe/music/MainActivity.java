package com.tinghe.music;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.HorizontalScrollView;
import android.widget.ProgressBar;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;

import java.lang.ref.WeakReference;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private enum Tab {
        DISCOVER("发现", "compass"), SEARCH("搜索", "search"),
        MINE("我的", "user");

        final String title;
        final String icon;

        Tab(String title, String icon) {
            this.title = title;
            this.icon = icon;
        }
    }

    private enum ThemeMode {
        SYSTEM("跟随系统", "device"), LIGHT("白天", "sun"), DARK("黑夜", "moon");

        final String title;
        final String icon;

        ThemeMode(String title, String icon) {
            this.title = title;
            this.icon = icon;
        }
    }

    private enum Page { MAIN, PLAYER, APPEARANCE, CHART, CHARTS, RECOMMENDATIONS, DISCOVER_PLAYLIST, FAVORITES, CATEGORY, DAILY_MIX }
    private record PageReturn(Page page, int scroll) {}
    private record SongRowBinding(Catalog.Song song, LinearLayout row, TextView titleView, PlayingEqView eq,
                                  int baseBg, boolean enabled, boolean hasSwipeWrap) {}
    private record OriginCardBinding(String originKey, View card, View idleIcon, PlayingEqView eq,
                                     boolean tintedStroke, int idleBgColor, int radiusDp) {}

    private static final String THEME_KEY = "theme";
    private static final String SONOS_ADDRESS_KEY = "sonosAddress";
    private static final String SONOS_ID_KEY = "sonosId";
    private static final String SAVED_DLNA_KEY = "savedDlnaDevices";
    private record SavedDlna(String id, String name, String model, URI location) {}
    private static final String SKIPPED_UPDATE_KEY = "skippedUpdateVersion";
    private static final int CHART_PREVIEW_SIZE = 10;
    private static final int GRID_PREVIEW_SIZE = 6;
    private static final long CHART_REFRESH_INTERVAL = 5 * 60_000L;
    private ThemeMode themeMode;
    private boolean dark;
    private UiTheme theme;
    private int paper, surface, ink, muted, accent, soft, onAccent, line, panelMuted;
    private int sonosColor, sonosSoft, switchColor, switchSoft, dangerColor, dangerSoft;
    private Page page = Page.MAIN;
    private int platformIndex;
    private LxSources lxSources;
    private SearchHistoryStore searchHistory;
    private SavedRemotePlaylists savedRemotePlaylists;
    private Dialog sourceImportDialog;
    private Future<?> sourceImportTask;

    private final ExecutorService tasks = Executors.newFixedThreadPool(3);
    private final ExecutorService providers = Executors.newFixedThreadPool(6);
    private final ExecutorService artwork = Executors.newFixedThreadPool(5);
    private final ExecutorService lyricsPool = Executors.newFixedThreadPool(2);
    private final Map<CoverArt.Thumbnail, List<WeakReference<ImageView>>> pendingArtwork = new HashMap<>();
    private final Map<ImageView, CoverArt.Thumbnail> artworkToLoad = new WeakHashMap<>();
    private final List<SongRowBinding> browseRowBindings = new ArrayList<>();
    private final List<SongRowBinding> overlayRowBindings = new ArrayList<>();
    private final List<OriginCardBinding> originCardBindings = new ArrayList<>();
    private final List<String> recentPlayedOrigins = new ArrayList<>();
    private String activeOriginKey = "";
    private int coverSwipeDir;
    private String playerModeBanner = "";
    private final Runnable clearModeBanner = () -> {
        playerModeBanner = "";
        if (page == Page.PLAYER) updatePlayer();
    };
    private final Runnable artworkPrefetch = this::loadVisibleArtwork;
    private final List<Catalog.Song> favorites = new ArrayList<>();
    private final Map<Charts.Chart, ChartCache> chartCache = new HashMap<>();
    private record ChartCache(List<Charts.Entry> entries, long loadedAt, int nextPage) {}
    private static final class DiscoveryFeed<T> {
        final List<T> items = new ArrayList<>();
        int nextPage = 1;
        boolean loading;
        boolean failed;
    }
    private final Map<String, DiscoveryFeed<Charts.Listing>> chartDirectories = new HashMap<>();
    private final Map<String, DiscoveryFeed<RemotePlaylists.Listing>> recommendedPlaylists = new HashMap<>();
    private final ArrayDeque<PageReturn> pageHistory = new ArrayDeque<>();
    private final Handler chartRefreshHandler = new Handler(Looper.getMainLooper());
    private final Runnable chartRefreshCheck = new Runnable() {
        @Override public void run() {
            refreshStaleChart();
            chartRefreshHandler.postDelayed(this, 60_000);
        }
    };
    private Tab tab = Tab.DISCOVER;
    private FrameLayout root;
    private LinearLayout browseLayout;
    private LinearLayout overlayLayout;
    private FrameLayout browseHeader;
    private FrameLayout overlayHeader;
    private ScrollView browsePageScroll;
    private ScrollView overlayPageScroll;
    private LinearLayout pullRefreshBar;
    private TextView pullRefreshLabel;
    private ProgressBar pullRefreshSpinner;
    private float pullStartX;
    private float pullStartY;
    private boolean pullActive;
    private boolean pullHapticFired;
    private Tab playlistReturnTab;
    private LinearLayout browseBody;
    private LinearLayout overlayBody;
    private boolean browseRendered;
    private boolean browseDirty;
    private FrameLayout header;
    private FrameLayout nav;
    private LinearLayout navRow;
    private View navIndicator;
    private int navHoverIndex = -1;
    private LinearLayout[] tabs;
    private TextView[] tabLabels;
    private Glyph[] tabIcons;
    private boolean keyboardVisible;
    private int browseScroll;

    private ScrollView pageScroll;
    private Charts.Chart activeChart;
    private Charts.Chart homeChart;
    private ChartCache chartRows;
    private boolean chartLoading;
    private boolean chartRefreshing;
    private boolean chartRefreshFailed;
    private boolean chartFailed;
    private Future<?> chartPlayTask;
    private boolean chartPreparing;
    private int chartGeneration;
    private PlaylistLibrary library;
    private TasteProfileStore tasteProfile;
    private List<RecommendationEngine.RecommendedSong> dailyMix = new ArrayList<>();
    private List<RecommendationEngine.RecommendedSong> dailyReserve = new ArrayList<>();
    private String dailySubtitle = "";
    private boolean dailyLoading;
    private boolean roamingStarting;
    private PlaylistLibrary.Playlist activeList;
    private List<Catalog.Song> results = Collections.emptyList();
    private List<String> offlineSources = Collections.emptyList();
    private Future<?> searchTask;
    private Future<?> playlistSearchTask;
    private List<RemotePlaylists.Listing> playlistResults = Collections.emptyList();
    private Map<String, Integer> nextSongPages = Collections.emptyMap();
    private Map<String, Integer> nextPlaylistPages = Collections.emptyMap();
    private boolean playlistSearchUnavailable;
    private boolean songPagingFailed;
    private RemotePlaylists.Listing activeRemoteList;
    private List<Catalog.Song> remoteTracks;
    private Future<?> remoteListTask;
    private int remoteListGeneration;
    private int searchScroll;
    private boolean playlistsLoading;
    private boolean remoteListFailed;
    private PlaybackService playback;
    private PlaybackService.Snapshot now;
    private LinearLayout body;
    private LinearLayout searchBox;
    private OrbitMiniPlayerLayout dock;
    private LinearLayout bottomStack;
    private LinearLayout playerFooter;
    private TextView dockTitle;
    private TextView dockSubtitle;
    private Glyph dockPlay;
    private Glyph dockNext;
    private Glyph dockCast;
    private List<String> hotSearchTerms = Collections.emptyList();
    private long hotSearchLoadedAt;
    private boolean hotSearchLoading;
    private EditText searchInput;
    private ImageView dockArt;
    private ImageView playerArt;
    private FrameLayout playerCover;
    private int playerCoverLimit;
    private LinearLayout playerIdentity;
    private int playerIdentityGap;
    private Bitmap playerArtwork;
    private PlayerBackdrop playerBackdrop;
    private TextView playerTitle;
    private TextView playerArtist;
    private TextView playerQuality;
    private Glyph playerMode;
    private Glyph playerCast;
    private Glyph playerFavorite;
    private TextView playerElapsed;
    private TextView playerDuration;
    private TextView playerMessage;
    private Dialog sheet;
    private SeekBar castVolume;
    private TextView castVolumeValue;
    private boolean volumeDragging;
    private boolean scanning;
    private boolean scanComplete;
    private long scannedAt;
    private List<Renderer.Device> outputs = Collections.emptyList();
    private LinearLayout outputRows;
    private LinearLayout sonosRows;
    private LinearLayout queueRows;
    private URI sonosAddress;
    private String sonosId;
    private UpdateChecker.Release availableUpdate;
    private boolean checkingUpdate;
    private Renderer.Device savedSonos;
    private final List<SavedDlna> savedDlnaList = new ArrayList<>();
    private final Map<String, Renderer.Device> resolvedDlna = new HashMap<>();
    private boolean checkingSonos;
    private String sonosStatus = "";
    private final Map<String, String> deviceOccupancy = new HashMap<>();

    private SeekBar playerPosition;
    private WaveformSeekView playerWaveSeek;
    private VinylVisualizerView playerVinyl;
    private View playerCoverStage;
    private View playerLyricsContainer;
    private ImageView playerLyricsArt;
    private TextView playerLyricsTitle;
    private TextView playerLyricsArtist;
    private boolean playerCoverScaledUp = true;
    private int searchFilter; // 0: all, 1: songs, 2: artists, 3: playlists
    private LinearLayout searchSongsContainer;
    private int searchSongsRenderedCount;
    private String searchSongsFilterSignature = "";
    private final Map<Charts.Chart, String> chartHeroCoverCache = new HashMap<>();
    private String playlistFilterQuery = "";
    private int playlistSortMode = ListFilterSort.SORT_DEFAULT;
    private String playlistFilterScope = "";
    private Runnable pendingChunkAppender;
    private float tabSwipeDownX;
    private float tabSwipeDownY;
    private boolean tabSwipeEligible;
    private String searchPlatformFilter = ""; // "" = all platforms
    private String activeCategoryTitle = "";
    private String activeCategoryQuery = "";
    private int activeCategoryColor;
    private List<Catalog.Song> categorySongs = Collections.emptyList();
    private boolean categoryLoading;
    private int categoryGeneration;
    private int minePlaylistFilter; // 0: all, 1: owned, 2: saved
    private List<String> searchSuggestions = Collections.emptyList();
    private String suggestQuery = "";
    private final Runnable suggestDebounce = this::fetchSearchSuggestions;
    private static final int REQ_PICK_LX_JS = 4102;
    private static final int REQ_EXPORT_BACKUP = 4103;
    private static final int REQ_IMPORT_BACKUP = 4104;
    private LyricsView playerLyricsView;
    private TextView playerLyricsOffsetLabel;
    private TextView playerLyricsTransToggle;
    private TextView playerSleepPill;
    private android.animation.ObjectAnimator sleepPulseAnimator;
    private final Runnable sleepCountdownTick = new Runnable() {
        @Override public void run() {
            syncSleepPill();
            if (playback != null && playback.sleepRemainingMs() > 0 && playerSleepPill != null && page == Page.PLAYER) {
                hudHandler.postDelayed(this, 1_000L);
            }
        }
    };
    private boolean lyricsShowTranslation = true;
    private boolean playerLyricsMode;
    private String lyricsTrackKey = "";
    private String prefetchedLyricsKey = "";
    private Future<?> lyricsTask;
    private LinearLayout playerSourceRibbon;
    private TextView playerSourceText;
    private LinearLayout playerOutputPill;
    private TextView playerOutputPillLabel;
    private View playerOutputPillDot;
    private LinearLayout globalOutputPill;
    private TextView globalOutputPillLabel;
    private View globalOutputPillDot;
    private LinearLayout playerSonosInline;
    private TextView playerSonosName;
    private SeekBar playerSonosVolume;
    private TextView playerSonosVolumeText;
    private LinearLayout sonosVolumeHud;
    private View sonosHudFill;
    private TextView sonosHudText;
    private final Handler hudHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideSonosHud = () -> {
        if (sonosVolumeHud == null) return;
        sonosVolumeHud.animate().alpha(0f).setDuration(220)
                .withEndAction(() -> sonosVolumeHud.setVisibility(View.GONE)).start();
    };
    private Glyph playerPlay;
    private Glyph playerPrevious;
    private Glyph playerNext;
    private boolean dragging;
    private boolean loading;
    private boolean requested;
    private String searchQuery = "";
    private int searchGeneration;

    private final ServiceConnection link = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            playback = ((PlaybackService.Link) binder).service();
            playback.observe(MainActivity.this::showPlayback);
            refreshBrowse();
        }
        @Override public void onServiceDisconnected(ComponentName name) { playback = null; }
    };

    @Override public void onCreate(Bundle saved) {
        themeMode = ThemeMode.valueOf(getPreferences(MODE_PRIVATE).getString(THEME_KEY, ThemeMode.SYSTEM.name()));
        boolean systemDark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        dark = themeMode == ThemeMode.DARK || (themeMode == ThemeMode.SYSTEM && systemDark);
        setTheme(dark ? R.style.AppThemeDark : R.style.AppThemeLight);
        super.onCreate(saved);
        theme = UiTheme.of(dark);
        paper = theme.canvas;
        surface = theme.surface;
        ink = theme.ink;
        muted = theme.muted;
        accent = theme.accent;
        soft = theme.accentSoft;
        line = theme.line;
        panelMuted = theme.elevated;
        onAccent = theme.onAccent;
        sonosColor = theme.sonos;
        sonosSoft = theme.sonosSoft;
        switchColor = theme.switchColor;
        switchSoft = theme.switchSoft;
        dangerColor = theme.danger;
        dangerSoft = theme.dangerSoft;
        loadFavorites();
        loadRecentPlayedOrigins();
        lyricsShowTranslation = getPreferences(MODE_PRIVATE).getBoolean("lyrics_show_translation", true);
        loadSonosAddress();
        lxSources = new LxSources(this);
        searchHistory = new SearchHistoryStore(getPreferences(MODE_PRIVATE));
        savedRemotePlaylists = new SavedRemotePlaylists(getPreferences(MODE_PRIVATE));
        library = new PlaylistLibrary(getPreferences(MODE_PRIVATE));
        tasteProfile = new TasteProfileStore(getSharedPreferences(TasteProfileStore.PREFS_NAME, MODE_PRIVATE));
        tasteProfile.bootstrapIfNeeded(favorites, library, null);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::handleBackNavigation);
        }
        if (saved != null) {
            String savedTab = saved.getString("tab", Tab.DISCOVER.name());
            try { tab = Tab.valueOf(savedTab); }
            catch (IllegalArgumentException migrated) { tab = Tab.MINE; }
            page = Page.valueOf(saved.getString("page", Page.MAIN.name()));
            ArrayList<String> previous = saved.getStringArrayList("previousPages");
            int[] scrolls = saved.getIntArray("previousScrolls");
            if (previous != null && scrolls != null && previous.size() == scrolls.length) {
                for (int i = 0; i < scrolls.length; i++) {
                    pageHistory.addLast(new PageReturn(Page.valueOf(previous.get(i)), scrolls[i]));
                }
            }
            if (page == Page.DISCOVER_PLAYLIST && saved.getStringArray("remoteList") == null) page = Page.MAIN;
            platformIndex = Math.max(0, Math.min(saved.getInt("platform"), Charts.PLATFORMS.size() - 1));
            String id = saved.getString("list");
            activeList = library.all().stream().filter(list -> list.id().equals(id)).findFirst().orElse(null);
        }
        build();
        if (platformIndex < Charts.PLATFORMS.size()) {
            var charts = Charts.PLATFORMS.get(platformIndex).charts();
            int chartIndex = saved == null ? 0 : saved.getInt("chart");
            Charts.Chart chart = charts.get(Math.max(0, Math.min(chartIndex, charts.size() - 1)));
            homeChart = chart;
            if (saved != null) {
                String chartId = saved.getString("chartId", "");
                String title = saved.getString("chartTitle", "");
                if (chartId.matches("[0-9]+") && !title.isEmpty()) chart = new Charts.Chart(chart.platform(), title, chartId);
            }
            openChart(chart, false);
        } else render();
        if (saved != null) {
            String query = saved.getString("query", "");
            if (!query.isEmpty()) search(query);
            searchInput.setText(saved.getString("searchText", query));
            browseScroll = saved.getInt("browseScroll");
            searchScroll = saved.getInt("searchScroll");
            String[] remote = saved.getStringArray("remoteList");
            if ((tab == Tab.SEARCH || page == Page.DISCOVER_PLAYLIST
                    || pageHistory.stream().anyMatch(previous -> previous.page() == Page.DISCOVER_PLAYLIST))
                    && remote != null && remote.length == 4) {
                loadRemotePlaylist(new RemotePlaylists.Listing(remote[0], remote[1], remote[2], remote[3],
                        saved.getInt("remoteCount")));
            }
            pageScroll.post(() -> pageScroll.scrollTo(0, saved.getInt("scroll")));
        }
        bindService(new Intent(this, PlaybackService.class), link, BIND_AUTO_CREATE);
        tasks.execute(() -> {
            lxSources.refreshOldSources();
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                if (tab == Tab.DISCOVER) refreshBrowse();
            });
        });
        checkForUpdates(false);
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (playback != null && now != null && now.output() != null) {
            int code = event.getKeyCode();
            if (code == android.view.KeyEvent.KEYCODE_VOLUME_UP || code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) {
                if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                    int delta = code == android.view.KeyEvent.KEYCODE_VOLUME_UP ? 4 : -4;
                    int base = now.volume() >= 0 ? now.volume() : 30;
                    int next = Math.max(0, Math.min(100, base + delta));
                    playback.adjustRemoteVolume(delta);
                    if (page != Page.PLAYER) showSonosVolumeHud(next);
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void showSonosVolumeHud(int percent) {
        if (sonosVolumeHud == null || sonosHudFill == null || sonosHudText == null) return;
        int clamped = Math.max(0, Math.min(100, percent));
        sonosHudText.setText(clamped + "%");
        int trackPx = dp(96);
        int fillPx = Math.max(dp(4), Math.round(trackPx * (clamped / 100f)));
        var lp = sonosHudFill.getLayoutParams();
        lp.height = fillPx;
        sonosHudFill.setLayoutParams(lp);
        sonosVolumeHud.animate().cancel();
        if (sonosVolumeHud.getVisibility() != View.VISIBLE) {
            sonosVolumeHud.setAlpha(0f);
            sonosVolumeHud.setVisibility(View.VISIBLE);
        }
        sonosVolumeHud.animate().alpha(1f).setDuration(120).start();
        hudHandler.removeCallbacks(hideSonosHud);
        hudHandler.postDelayed(hideSonosHud, 2_000L);
    }

    @Override protected void onStart() {
        super.onStart();
        chartRefreshCheck.run();
        if (page != Page.PLAYER && now != null && now.song() != null) {
            syncVisibleSongRows(true);
        }
    }

    @Override protected void onStop() {
        chartRefreshHandler.removeCallbacks(chartRefreshCheck);
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("tab", tab.name());
        state.putString("page", page.name());
        ArrayList<String> previous = new ArrayList<>();
        int[] scrolls = new int[pageHistory.size()];
        for (PageReturn item : pageHistory) {
            scrolls[previous.size()] = item.scroll();
            previous.add(item.page().name());
        }
        state.putStringArrayList("previousPages", previous);
        state.putIntArray("previousScrolls", scrolls);
        state.putInt("platform", platformIndex);
        if (activeChart != null) {
            state.putInt("chart", Charts.PLATFORMS.get(platformIndex).charts().indexOf(homeChart));
            state.putString("chartId", activeChart.id());
            state.putString("chartTitle", activeChart.title());
        }
        if (activeList != null) state.putString("list", activeList.id());
        if (activeRemoteList != null) {
            state.putStringArray("remoteList", new String[] {activeRemoteList.platform(), activeRemoteList.id(),
                    activeRemoteList.title(), activeRemoteList.artwork()});
            state.putInt("remoteCount", activeRemoteList.count());
        }
        state.putInt("searchScroll", searchScroll);
        state.putString("query", searchQuery);
        state.putString("searchText", searchInput.getText().toString());
        state.putInt("scroll", pageScroll.getScrollY());
        state.putInt("browseScroll", browseScroll);
    }

    private void build() {
        root = new FrameLayout(this);
        root.setBackgroundColor(paper);
        View decor = getWindow().getDecorView();
        int lightBars = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                syncSystemBars();
                var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                var ime = insets.getInsets(WindowInsets.Type.ime());
                root.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
                keyboardVisible = insets.isVisible(WindowInsets.Type.ime());
                updateChrome();
                return WindowInsets.CONSUMED;
            });
        } else {
            syncSystemBars();
        }
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().setNavigationBarContrastEnforced(false);
            root.setForceDarkAllowed(false);
        }
        root.setFocusableInTouchMode(true);
        browseLayout = column();
        browseHeader = new FrameLayout(this);
        browseLayout.addView(browseHeader, sized(-1, 64));
        root.addView(browseLayout, new FrameLayout.LayoutParams(-1, -1));

        searchBox = row();
        searchBox.setBackground(shape(theme.inputBg, 12));
        searchBox.setPadding(dp(12), 0, dp(6), 0);
        Glyph searchLead = new Glyph("search", muted);
        searchLead.setGlyphSize(17);
        searchBox.addView(searchLead, sized(28, 44));
        searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setTextSize(14.5f);
        searchInput.setTextColor(ink);
        searchInput.setHintTextColor(muted);
        searchInput.setHint("搜索歌曲、歌手或歌单");
        searchInput.setBackgroundColor(Color.TRANSPARENT);
        searchInput.setPadding(dp(6), 0, dp(4), 0);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setOnEditorActionListener((view, action, key) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH && (key == null || key.getKeyCode() != 66)) return false;
            if (key == null || key.getAction() == android.view.KeyEvent.ACTION_UP) runSearch(searchInput.getText().toString());
            return true;
        });
        searchBox.addView(searchInput, new LinearLayout.LayoutParams(0, dp(44), 1));
        Glyph clear = icon("close", "清空搜索", muted, this::clearSearch);
        clear.setVisibility(View.GONE);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                clear.setVisibility(text.length() == 0 ? View.GONE : View.VISIBLE);
                String q = text.toString().trim();
                hudHandler.removeCallbacks(suggestDebounce);
                if (q.isEmpty()) {
                    suggestQuery = "";
                    if (!searchSuggestions.isEmpty()) {
                        searchSuggestions = Collections.emptyList();
                        if (page == Page.MAIN && tab == Tab.SEARCH && !requested) render();
                    }
                } else if (!requested || !q.equals(searchQuery)) {
                    requested = false;
                    suggestQuery = q;
                    hudHandler.postDelayed(suggestDebounce, 220L);
                }
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        searchBox.addView(clear, sized(36, 40));
        LinearLayout.LayoutParams searchBounds = matchWrap();
        searchBounds.setMargins(dp(18), 0, dp(18), dp(8));
        browseLayout.addView(searchBox, searchBounds);

        pullRefreshBar = row();
        pullRefreshBar.setGravity(Gravity.CENTER);
        pullRefreshBar.setVisibility(View.GONE);
        pullRefreshSpinner = new ProgressBar(this);
        pullRefreshSpinner.setIndeterminateTintList(ColorStateList.valueOf(accent));
        pullRefreshSpinner.setVisibility(View.GONE);
        pullRefreshBar.addView(pullRefreshSpinner, sized(18, 18));
        pullRefreshLabel = label("下拉刷新", 12, muted, true);
        pullRefreshLabel.setPadding(dp(8), 0, 0, 0);
        pullRefreshBar.addView(pullRefreshLabel);
        browseLayout.addView(pullRefreshBar, sized(-1, 0));

        browseBody = column();
        browsePageScroll = createPageScroll(browseBody);
        browsePageScroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> onPageScrolled());
        browsePageScroll.setOnTouchListener((view, event) -> handleDiscoveryPullToRefresh(event));
        browseBody.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (page == Page.MAIN) browsePageScroll.post(this::maybeLoadMoreSongs);
        });
        browseLayout.addView(browsePageScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        overlayLayout = column();
        overlayHeader = new FrameLayout(this);
        overlayLayout.addView(overlayHeader, sized(-1, 64));
        overlayBody = column();
        overlayPageScroll = createPageScroll(overlayBody);
        overlayPageScroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            onPageScrolled();
            if (page == Page.PLAYER) positionPlayerBackdrop();
        });
        root.getViewTreeObserver().addOnGlobalLayoutListener(this::scheduleVisibleArtwork);
        overlayLayout.addView(overlayPageScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        playerFooter = column();
        playerFooter.setPadding(dp(20), 0, dp(20), dp(12));
        playerFooter.setVisibility(View.GONE);
        overlayLayout.addView(playerFooter, matchWrap());
        root.addView(overlayLayout, new FrameLayout.LayoutParams(-1, -1));

        bottomStack = column();
        GradientDrawable stackFade = new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{paper, Color.argb(235, Color.red(paper), Color.green(paper), Color.blue(paper)), Color.TRANSPARENT});
        bottomStack.setBackground(stackFade);
        bottomStack.setPadding(dp(12), dp(18), dp(12), dp(10));
        dock = new OrbitMiniPlayerLayout(this);
        dock.setBackground(outline(theme.glassBg, 16, theme.glassStroke));
        dock.setElevation(dp(6));
        dock.setClipToOutline(true);
        dock.setOrbitColors(accent, Color.argb(34, Color.red(accent), Color.green(accent), Color.blue(accent)));
        dock.setSwipeListeners(
                () -> { if (playback != null) playback.step(1); },
                () -> { if (playback != null) playback.step(-1); },
                () -> { if (now != null && now.track() != null) showPlayer(); });
        LinearLayout dockRow = row();
        dockRow.setPadding(dp(10), 0, dp(6), 0);
        FrameLayout thumbnail = artwork(8);
        dockArt = (ImageView) thumbnail.getChildAt(1);
        dockRow.addView(thumbnail, sized(40, 40));
        LinearLayout dockText = column();
        dockText.setGravity(Gravity.CENTER_VERTICAL);
        dockText.setPadding(dp(10), 0, dp(4), 0);
        dockTitle = single("声屿音乐", 13.5f, ink, true);
        dockSubtitle = single("轻点探索音乐", 11.5f, muted, false);
        dockText.addView(dockTitle);
        gap(dockText, 1);
        dockText.addView(dockSubtitle);
        dockRow.addView(dockText, new LinearLayout.LayoutParams(0, -1, 1));
        View.OnClickListener open = view -> {
            if (now == null || now.track() == null) showOutputs();
            else showPlayer();
        };
        dockText.setOnClickListener(open);
        thumbnail.setOnClickListener(open);
        dockPlay = icon("play", "播放", ink, () -> {
            if (playback != null) {
                keepService();
                playback.toggle();
            }
        });
        dockPlay.setGlyphSize(23);
        dockPlay.setVisibility(View.GONE);
        attachPressSpring(dockPlay);
        dockRow.addView(dockPlay, sized(44, 44));
        dockNext = icon("next", "下一首", ink, () -> { if (playback != null) playback.step(1); });
        dockNext.setGlyphSize(21);
        dockNext.setVisibility(View.GONE);
        attachPressSpring(dockNext);
        LinearLayout.LayoutParams nextLp = sized(44, 44);
        nextLp.leftMargin = dp(2);
        dockRow.addView(dockNext, nextLp);
        dockCast = null;
        dock.addView(dockRow, new FrameLayout.LayoutParams(-1, dp(58)));
        LinearLayout.LayoutParams dockParams = matchWrap();
        dockParams.bottomMargin = dp(8);
        bottomStack.addView(dock, dockParams);

        nav = new FrameLayout(this) {
            private float navDownX;
            private boolean navDragging;
            private final int navSlop = android.view.ViewConfiguration.get(MainActivity.this).getScaledTouchSlop();

            @Override
            public boolean onInterceptTouchEvent(android.view.MotionEvent ev) {
                if (navRow == null || navIndicator == null || tabs == null || tabs.length == 0 || navRow.getWidth() <= 0) {
                    return false;
                }
                switch (ev.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN -> {
                        navDownX = ev.getX();
                        navDragging = false;
                        navHoverIndex = tab.ordinal();
                        return false;
                    }
                    case android.view.MotionEvent.ACTION_MOVE -> {
                        if (!navDragging && Math.abs(ev.getX() - navDownX) > navSlop * 0.55f) {
                            navDragging = true;
                            navIndicator.animate().cancel();
                            navIndicator.animate().scaleX(1.04f).scaleY(0.92f).setDuration(110L).start();
                            return true;
                        }
                        return false;
                    }
                    case android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        navDragging = false;
                        return false;
                    }
                    default -> { return false; }
                }
            }

            @Override
            public boolean onTouchEvent(android.view.MotionEvent ev) {
                if (navRow == null || navIndicator == null || tabs == null || tabs.length == 0) return false;
                int rowW = navRow.getWidth();
                if (rowW <= 0) return false;
                int slotW = rowW / tabs.length;
                float localX = ev.getX() - getPaddingLeft();
                switch (ev.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN -> {
                        navDownX = ev.getX();
                        navDragging = false;
                        navHoverIndex = tab.ordinal();
                        return true;
                    }
                    case android.view.MotionEvent.ACTION_MOVE -> {
                        if (!navDragging && Math.abs(ev.getX() - navDownX) > navSlop * 0.55f) {
                            navDragging = true;
                            navIndicator.animate().cancel();
                            navIndicator.animate().scaleX(1.04f).scaleY(0.92f).setDuration(110L).start();
                        }
                        if (navDragging) {
                            float maxTx = (tabs.length - 1) * slotW;
                            float tx = Math.max(0f, Math.min(maxTx, localX - slotW * 0.5f));
                            navIndicator.setTranslationX(tx);
                            int hover = Math.max(0, Math.min(tabs.length - 1, (int) (localX / slotW)));
                            if (hover != navHoverIndex) {
                                navHoverIndex = hover;
                                performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                                for (int i = 0; i < tabs.length; i++) {
                                    boolean active = i == hover;
                                    tabIcons[i].recolor(active ? accent : muted);
                                    tabLabels[i].setTextColor(active ? accent : muted);
                                    if (active) {
                                        tabIcons[i].animate().cancel();
                                        tabIcons[i].setScaleX(0.86f);
                                        tabIcons[i].setScaleY(0.86f);
                                        tabIcons[i].animate().scaleX(1.06f).scaleY(1.06f).setDuration(140L).start();
                                    } else {
                                        tabIcons[i].animate().cancel();
                                        tabIcons[i].animate().scaleX(1f).scaleY(1f).setDuration(120L).start();
                                    }
                                }
                            }
                            return true;
                        }
                        return true;
                    }
                    case android.view.MotionEvent.ACTION_UP -> {
                        int target = Math.max(0, Math.min(tabs.length - 1, (int) (localX / slotW)));
                        navDragging = false;
                        navHoverIndex = -1;
                        for (int i = 0; i < tabs.length; i++) {
                            tabIcons[i].animate().scaleX(1f).scaleY(1f).setDuration(140L).start();
                        }
                        animateNavIndicator(target);
                        if (target != tab.ordinal()) {
                            openTab(Tab.values()[target]);
                        } else {
                            for (int i = 0; i < tabs.length; i++) {
                                boolean active = i == tab.ordinal();
                                tabIcons[i].recolor(active ? accent : muted);
                                tabLabels[i].setTextColor(active ? accent : muted);
                            }
                        }
                        return true;
                    }
                    case android.view.MotionEvent.ACTION_CANCEL -> {
                        navDragging = false;
                        navHoverIndex = -1;
                        animateNavIndicator(tab.ordinal());
                        for (int i = 0; i < tabs.length; i++) {
                            boolean active = i == tab.ordinal();
                            tabIcons[i].recolor(active ? accent : muted);
                            tabLabels[i].setTextColor(active ? accent : muted);
                            tabIcons[i].animate().scaleX(1f).scaleY(1f).setDuration(140L).start();
                        }
                        return true;
                    }
                    default -> { return false; }
                }
            }
        };
        nav.setBackground(outline(theme.glassBg, 18, theme.glassStroke));
        nav.setElevation(dp(8));
        nav.setPadding(dp(6), dp(4), dp(6), dp(4));
        navIndicator = new View(this);
        navIndicator.setBackground(shape(soft, 14));
        nav.addView(navIndicator, new FrameLayout.LayoutParams(0, dp(48), Gravity.START | Gravity.CENTER_VERTICAL));

        navRow = row();
        tabs = new LinearLayout[Tab.values().length];
        tabLabels = new TextView[tabs.length];
        tabIcons = new Glyph[tabs.length];
        for (Tab destination : Tab.values()) {
            int i = destination.ordinal();
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER);
            item.setBackground(ripple(Color.TRANSPARENT, 14));
            item.setOnClickListener(view -> openTab(destination));
            item.setContentDescription(destination.title);
            Glyph glyph = new Glyph(destination.icon, muted);
            glyph.setGlyphSize(22);
            TextView title = single(destination.title, 10.5f, muted, true);
            title.setGravity(Gravity.CENTER);
            item.addView(glyph, sized(24, 24));
            gap(item, 2);
            item.addView(title, matchWrap());
            tabs[i] = item;
            tabLabels[i] = title;
            tabIcons[i] = glyph;
            navRow.addView(item, new LinearLayout.LayoutParams(0, dp(48), 1));
        }
        nav.addView(navRow, new FrameLayout.LayoutParams(-1, dp(48)));
        navRow.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or2, ob) -> {
            int w = r - l;
            if (w > 0 && tabs.length > 0) {
                int slotW = w / tabs.length;
                var lp = navIndicator.getLayoutParams();
                if (lp.width != slotW) {
                    lp.width = slotW;
                    navIndicator.setLayoutParams(lp);
                    navIndicator.setTranslationX(tab.ordinal() * slotW);
                }
            }
        });
        bottomStack.addView(nav, matchWrap());
        FrameLayout.LayoutParams stackParams = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        root.addView(bottomStack, stackParams);

        // Vertical Sonos Volume HUD on top-right when adjusting speaker volume outside fullscreen player
        sonosVolumeHud = column();
        sonosVolumeHud.setGravity(Gravity.CENTER_HORIZONTAL);
        sonosVolumeHud.setPadding(dp(8), dp(12), dp(8), dp(10));
        sonosVolumeHud.setBackground(outline(surface, 22, sonosColor));
        sonosVolumeHud.setElevation(dp(8));
        sonosVolumeHud.setVisibility(View.GONE);
        Glyph hudIcon = new Glyph("casting", sonosColor);
        hudIcon.setGlyphSize(16);
        sonosVolumeHud.addView(hudIcon, sized(20, 20));
        gap(sonosVolumeHud, 8);
        FrameLayout hudTrack = new FrameLayout(this);
        hudTrack.setBackground(shape(sonosSoft, 99));
        hudTrack.setClipToOutline(true);
        sonosHudFill = new View(this);
        sonosHudFill.setBackground(shape(sonosColor, 99));
        hudTrack.addView(sonosHudFill, new FrameLayout.LayoutParams(-1, dp(32), Gravity.BOTTOM));
        sonosVolumeHud.addView(hudTrack, sized(8, 96));
        gap(sonosVolumeHud, 8);
        sonosHudText = single("30%", 11, sonosColor, true);
        sonosHudText.setGravity(Gravity.CENTER);
        sonosVolumeHud.addView(sonosHudText, matchWrap());
        FrameLayout.LayoutParams hudParams = new FrameLayout.LayoutParams(dp(48), -2, Gravity.END | Gravity.TOP);
        hudParams.setMargins(0, dp(124), dp(14), 0);
        root.addView(sonosVolumeHud, hudParams);
        selectPageViews();
        updateChrome();
        setContentView(root);
        root.requestFocus();
    }

    private ScrollView createPageScroll(LinearLayout content) {
        ScrollView scroll = new ScrollView(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                if (page == Page.PLAYER && content == overlayBody && playerCover != null
                        && MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED) {
                    var bounds = (android.view.ViewGroup.MarginLayoutParams) playerCover.getLayoutParams();
                    int width = MeasureSpec.getSize(widthSpec) - content.getPaddingLeft() - content.getPaddingRight();
                    int height = MeasureSpec.getSize(heightSpec) - content.getPaddingTop()
                            - content.getPaddingBottom() - bounds.topMargin;
                    if (playerIdentity.getParent() == content) {
                        playerIdentity.measure(MeasureSpec.makeMeasureSpec(Math.max(1, width), MeasureSpec.EXACTLY),
                                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                        height -= playerIdentity.getMeasuredHeight() + playerIdentityGap;
                    }
                    int size = Math.max(1, Math.min(playerCoverLimit, Math.min(width, height)));
                    bounds.width = size;
                    bounds.height = size;
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        return scroll;
    }

    private void selectPageViews() {
        boolean browsing = page == Page.MAIN;
        header = browsing ? browseHeader : overlayHeader;
        pageScroll = browsing ? browsePageScroll : overlayPageScroll;
        body = browsing ? browseBody : overlayBody;
    }

    private void syncSystemBars() {
        boolean forceDarkBars = dark || page == Page.PLAYER;
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = root != null ? root.getWindowInsetsController()
                    : getWindow().getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(forceDarkBars ? 0 : mask, mask);
            }
        } else {
            int lightBars = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            getWindow().getDecorView().setSystemUiVisibility(forceDarkBars ? 0 : lightBars);
        }
    }

    private void updateChrome() {
        syncSystemBars();
        boolean main = page == Page.MAIN;
        boolean primary = !inDetail();
        browseLayout.setVisibility(main ? View.VISIBLE : View.INVISIBLE);
        overlayLayout.setVisibility(main ? View.GONE : View.VISIBLE);
        searchBox.setVisibility(primary && tab == Tab.SEARCH ? View.VISIBLE : View.GONE);
        boolean hasTrack = now != null && now.track() != null;
        boolean showDock = page != Page.PLAYER && page != Page.APPEARANCE && !keyboardVisible && hasTrack;
        boolean discoveryDetail = page == Page.CHART || page == Page.CHARTS || page == Page.RECOMMENDATIONS
                || page == Page.DISCOVER_PLAYLIST;
        boolean showNav = main && primary && !keyboardVisible && !discoveryDetail;
        dock.setVisibility(showDock ? View.VISIBLE : View.GONE);
        playerFooter.setVisibility(page == Page.PLAYER && hasTrack ? View.VISIBLE : View.GONE);
        nav.setVisibility(showNav ? View.VISIBLE : View.GONE);
        if (bottomStack != null) bottomStack.setVisibility(showDock || showNav ? View.VISIBLE : View.GONE);
        for (Tab item : Tab.values()) {
            int i = item.ordinal();
            boolean selected = tab == item;
            tabs[i].setSelected(selected);
            tabs[i].setBackground(ripple(Color.TRANSPARENT, 14));
            tabLabels[i].setTextColor(selected ? accent : muted);
            tabLabels[i].setTypeface(null, Typeface.BOLD);
            tabIcons[i].recolor(selected ? accent : muted);
        }
        scheduleVisibleArtwork();
    }

    private boolean inDetail() {
        return tab == Tab.MINE && activeList != null
                || tab == Tab.SEARCH && activeRemoteList != null;
    }

    private void openTab(Tab selected) {
        if (selected != Tab.DISCOVER) cancelChartPlay();
        if (selected != Tab.SEARCH) hideKeyboard();
        if (tab == selected && inDetail()) {
            activeList = null;
            if (activeRemoteList != null) closeRemotePlaylist();
        }
        if (tab == Tab.DISCOVER && activeRemoteList != null) closeRemotePlaylist();
        if (tab == Tab.DISCOVER && homeChart != null && !homeChart.equals(activeChart)) {
            activeChart = homeChart;
            chartRows = chartCache.get(homeChart);
            chartLoading = false;
            chartRefreshing = false;
            chartRefreshFailed = false;
            chartFailed = false;
            chartGeneration++;
            cancelChartPlay();
        }
        boolean switchedTab = (tab != selected);
        int direction = selected.ordinal() - tab.ordinal();
        playlistReturnTab = null;
        pullActive = false;
        hidePullRefreshBar();
        pageHistory.clear();
        tab = selected;
        page = Page.MAIN;
        browsePageScroll.scrollTo(0, 0);
        render();
        if (switchedTab) {
            animateNavIndicator(selected.ordinal());
            Glyph activeIcon = tabIcons != null && selected.ordinal() < tabIcons.length ? tabIcons[selected.ordinal()] : null;
            if (activeIcon != null) {
                activeIcon.animate().cancel();
                activeIcon.setScaleX(0.80f);
                activeIcon.setScaleY(0.80f);
                activeIcon.animate().scaleX(1f).scaleY(1f)
                        .setDuration(240L)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(2.5f))
                        .start();
            }
            if (browseBody != null) {
                browseBody.animate().cancel();
                browseBody.setTranslationY(0f);
                browseBody.setTranslationX(direction >= 0 ? dp(28) : -dp(28));
                browseBody.setAlpha(0.35f);
                browseBody.animate().translationX(0f).alpha(1f)
                        .setDuration(220L)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(2.2f))
                        .start();
            }
        }
        refreshStaleChart();
    }

    private void animateNavIndicator(int targetIndex) {
        if (navIndicator == null || navRow == null || tabs == null || tabs.length == 0) return;
        int w = navRow.getWidth();
        if (w <= 0) return;
        int slotW = w / tabs.length;
        navIndicator.animate().cancel();
        navIndicator.animate()
                .translationX(targetIndex * slotW)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(240L)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(2.2f))
                .start();
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        if (page == Page.MAIN && !inDetail() && (sheet == null || !sheet.isShowing())) {
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN -> {
                    tabSwipeDownX = ev.getRawX();
                    tabSwipeDownY = ev.getRawY();
                    tabSwipeEligible = !isTouchInsideHorizontalChild(browseLayout, ev.getRawX(), ev.getRawY())
                            && !isTouchInsideView(dock, ev.getRawX(), ev.getRawY())
                            && !isTouchInsideView(nav, ev.getRawX(), ev.getRawY());
                }
                case android.view.MotionEvent.ACTION_UP -> {
                    if (tabSwipeEligible) {
                        float dx = ev.getRawX() - tabSwipeDownX;
                        float dy = ev.getRawY() - tabSwipeDownY;
                        if (Math.abs(dx) > dp(72) && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                            Tab[] allTabs = Tab.values();
                            int nextIdx = tab.ordinal() + (dx < 0 ? 1 : -1);
                            if (nextIdx >= 0 && nextIdx < allTabs.length) {
                                tabSwipeEligible = false;
                                openTab(allTabs[nextIdx]);
                                return true;
                            }
                        }
                    }
                    tabSwipeEligible = false;
                }
                case android.view.MotionEvent.ACTION_CANCEL -> tabSwipeEligible = false;
                default -> {}
            }
        } else {
            tabSwipeEligible = false;
        }
        return super.dispatchTouchEvent(ev);
    }

    private static boolean isTouchInsideView(View v, float rawX, float rawY) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        return rawX >= loc[0] && rawX <= loc[0] + v.getWidth()
                && rawY >= loc[1] && rawY <= loc[1] + v.getHeight();
    }

    private static boolean isTouchInsideHorizontalChild(View v, float rawX, float rawY) {
        if (v == null || v.getVisibility() != View.VISIBLE || !isTouchInsideView(v, rawX, rawY)) return false;
        if (v instanceof HorizontalScrollView || v instanceof OrbitMiniPlayerLayout
                || v instanceof SwipeRevealLayout || v instanceof EditText) {
            return true;
        }
        if (v instanceof android.view.ViewGroup group) {
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                if (isTouchInsideHorizontalChild(group.getChildAt(i), rawX, rawY)) return true;
            }
        }
        return false;
    }

    private void runSearch(String input) {
        String query = input.trim();
        if (query.isEmpty()) {
            searchInput.requestFocus();
            getSystemService(InputMethodManager.class).showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
            return;
        }
        hudHandler.removeCallbacks(suggestDebounce);
        searchSuggestions = Collections.emptyList();
        suggestQuery = "";
        searchFilter = 0;
        searchPlatformFilter = "";
        searchInput.setText(query);
        searchInput.setSelection(query.length());
        hideKeyboard();
        openTab(Tab.SEARCH);
        search(query);
    }

    private void clearSearch() {
        searchGeneration++;
        hudHandler.removeCallbacks(suggestDebounce);
        searchSuggestions = Collections.emptyList();
        suggestQuery = "";
        searchFilter = 0;
        searchPlatformFilter = "";
        if (searchTask != null) searchTask.cancel(true);
        if (playlistSearchTask != null) playlistSearchTask.cancel(true);
        searchInput.setText("");
        searchQuery = "";
        requested = false;
        loading = false;
        playlistsLoading = false;
        playlistResults = Collections.emptyList();
        nextSongPages = Collections.emptyMap();
        nextPlaylistPages = Collections.emptyMap();
        playlistSearchUnavailable = false;
        songPagingFailed = false;
        results = Collections.emptyList();
        offlineSources = Collections.emptyList();
        pageScroll.scrollTo(0, 0);
        render();
    }

    private void search(String query) {
        int sequence = ++searchGeneration;
        if (searchTask != null) searchTask.cancel(true);
        if (playlistSearchTask != null) playlistSearchTask.cancel(true);
        searchQuery = query;
        if (searchHistory != null) searchHistory.record(query);
        playlistResults = Collections.emptyList();
        Map<String, Integer> enabledFirst = new java.util.LinkedHashMap<>();
        for (String p : SourcePreferences.enabledPlatforms(this)) enabledFirst.put(p, 1);
        nextSongPages = new java.util.LinkedHashMap<>(enabledFirst);
        nextPlaylistPages = new java.util.LinkedHashMap<>(enabledFirst);
        playlistSearchUnavailable = false;
        songPagingFailed = false;
        requested = true;
        results = Collections.emptyList();
        offlineSources = Collections.emptyList();
        loading = false;
        playlistsLoading = false;
        searchSongs(query, sequence, false);
        searchPlaylists(query, sequence, false);
        render();
    }

    private void searchSongs(String query, int sequence, boolean append) {
        if (loading || nextSongPages.isEmpty()) return;
        loading = true;
        Map<String, Integer> pages = new java.util.LinkedHashMap<>(nextSongPages);
        List<String> priority = SourcePreferences.enabledPlatforms(this);
        java.util.concurrent.atomic.AtomicInteger remaining = new java.util.concurrent.atomic.AtomicInteger(pages.size());
        Map<String, Integer> updatedNext = new java.util.concurrent.ConcurrentHashMap<>();
        List<String> failedPlatforms = java.util.Collections.synchronizedList(new ArrayList<>());
        java.util.concurrent.atomic.AtomicInteger succeededCount = new java.util.concurrent.atomic.AtomicInteger(0);
        for (Map.Entry<String, Integer> entry : pages.entrySet()) {
            String platform = entry.getKey();
            int pageNum = entry.getValue();
            providers.execute(() -> {
                Catalog.Page<Catalog.Track> pageResult = null;
                try {
                    pageResult = ChineseSources.search(platform, query, pageNum);
                } catch (Exception ignored) {}
                final Catalog.Page<Catalog.Track> reply = pageResult;
                if (reply != null) {
                    succeededCount.incrementAndGet();
                    if (reply.more()) updatedNext.put(platform, pageNum + 1);
                } else {
                    failedPlatforms.add(platform);
                    updatedNext.put(platform, pageNum);
                }
                boolean done = remaining.decrementAndGet() == 0;
                runOnUiThread(() -> {
                    if (sequence != searchGeneration || isDestroyed()) return;
                    if (reply != null && !reply.items().isEmpty()) {
                        results = Catalog.appendMerge(results, reply.items(), priority);
                        refreshFavorites(results);
                    }
                    offlineSources = new ArrayList<>(failedPlatforms);
                    if (done) {
                        loading = false;
                        Map<String, Integer> orderedNext = new java.util.LinkedHashMap<>();
                        for (String p : priority) {
                            Integer nextP = updatedNext.get(p);
                            if (nextP != null) orderedNext.put(p, nextP);
                        }
                        nextSongPages = orderedNext;
                        songPagingFailed = succeededCount.get() == 0 && !failedPlatforms.isEmpty();
                    }
                    renderSearchIfVisible(true);
                });
            });
        }
        if (append) renderSearchIfVisible(true);
    }

    private void searchPlaylists(String query, int sequence, boolean append) {
        if (playlistsLoading || nextPlaylistPages.isEmpty()) return;
        playlistsLoading = true;
        Map<String, Integer> pages = nextPlaylistPages;
        playlistSearchTask = tasks.submit(() -> {
            try {
                var found = Catalog.searchPages(pages, providers, (platform, page) -> RemotePlaylists.search(platform, query, page));
                runOnUiThread(() -> {
                    if (sequence != searchGeneration || isDestroyed()) return;
                    playlistsLoading = false;
                    nextPlaylistPages = found.nextPages();
                    playlistResults = RemotePlaylists.mergeSearch(playlistResults, found.groups(), query);
                    playlistSearchUnavailable = found.allOffline();
                    renderSearchIfVisible(append);
                });
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
        });
        if (append) renderSearchIfVisible(true);
    }

    private void renderSearchIfVisible(boolean keepScroll) {
        if (tab != Tab.SEARCH || activeRemoteList != null) return;
        if (page != Page.MAIN) {
            browseDirty = true;
            return;
        }
        String sig = searchQuery + "|" + searchPlatformFilter;
        if (keepScroll && searchFilter == 1 && searchSongsContainer != null
                && searchSongsContainer.isAttachedToWindow()
                && searchSongsRenderedCount > 0 && sig.equals(searchSongsFilterSignature)) {
            List<Catalog.Song> filtered = filterSearchSongs();
            if (filtered.size() > searchSongsRenderedCount && filtered.size() <= 80) {
                List<Catalog.Song> appended = filtered.subList(searchSongsRenderedCount, filtered.size());
                songsIntoOffset(searchSongsContainer, appended, null, PlaybackOrder.Mode.SEQUENTIAL,
                        null, filtered, paper, searchSongsRenderedCount);
                searchSongsRenderedCount = filtered.size();
                return;
            }
        }
        int scroll = pageScroll.getScrollY();
        render();
        if (keepScroll) pageScroll.post(() -> {
            if (page == Page.MAIN && tab == Tab.SEARCH && activeRemoteList == null) pageScroll.scrollTo(0, scroll);
        });
    }

    private List<Catalog.Song> filterSearchSongs() {
        List<Catalog.Song> filteredSongs = new ArrayList<>();
        for (Catalog.Song s : results) {
            if (searchPlatformFilter.isEmpty()) {
                filteredSongs.add(s);
            } else {
                List<Catalog.Track> matched = new ArrayList<>();
                for (Catalog.Track t : s.tracks()) {
                    if (searchPlatformFilter.equals(t.source())) matched.add(t);
                }
                if (!matched.isEmpty()) filteredSongs.add(new Catalog.Song(matched));
            }
        }
        return filteredSongs;
    }

    private void render() {
        selectPageViews();
        body.removeAllViews();
        if (body == browseBody) {
            searchSongsContainer = null;
            searchSongsRenderedCount = 0;
            originCardBindings.clear();
        }
        pendingChunkAppender = null;
        (body == browseBody ? browseRowBindings : overlayRowBindings).clear();
        body.setGravity(Gravity.TOP | Gravity.START);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        body.setPadding(dp(18), dp(6), dp(18), page == Page.MAIN ? dp(156) : (page == Page.APPEARANCE ? dp(28) : dp(96)));
        root.setBackgroundColor(paper);
        updateChrome();
        if (page == Page.PLAYER) {
            renderPlayer();
            return;
        }
        if (page == Page.APPEARANCE) {
            renderSettings();
            return;
        }
        if (page == Page.DAILY_MIX) {
            renderDailyMixPage();
            return;
        }
        if (page == Page.CHART) {
            setSubHeader(activeChart.title(), null);
            renderChart(false);
            return;
        }
        if (page == Page.CHARTS) {
            setSubHeader("更多榜单", null);
            renderChartDirectory(false);
            return;
        }
        if (page == Page.RECOMMENDATIONS) {
            setSubHeader("推荐歌单", null);
            renderRecommendations(false);
            return;
        }
        if (page == Page.DISCOVER_PLAYLIST) {
            if (activeRemoteList != null) renderRemotePlaylist();
            return;
        }
        if (page == Page.FAVORITES) {
            renderFavoritesPage();
            return;
        }
        if (page == Page.CATEGORY) {
            renderCategoryPage();
            return;
        }
        browseRendered = true;
        browseDirty = false;
        if (tab == Tab.DISCOVER) {
            renderDiscovery();
            return;
        }
        if (tab == Tab.MINE) {
            renderPlaylists();
            return;
        }
        if (tab == Tab.SEARCH && activeRemoteList != null) {
            renderRemotePlaylist();
            return;
        }
        setPrimaryHeader(tab.title);

        if (loading && playlistsLoading && results.isEmpty() && playlistResults.isEmpty()) {
            showLoading("正在搜索…");
            gap(body, 8);
            body.addView(label(searchQuery, 15, muted, false));
            return;
        }
        if (!requested) {
            if (!searchSuggestions.isEmpty()) {
                body.addView(label("搜索建议", 13, muted, true));
                gap(body, 8);
                for (int i = 0; i < searchSuggestions.size(); i++) {
                    String suggestion = searchSuggestions.get(i);
                    LinearLayout rowItem = row();
                    rowItem.setGravity(Gravity.CENTER_VERTICAL);
                    rowItem.setPadding(dp(4), dp(11), dp(4), dp(11));
                    rowItem.setBackground(ripple(Color.TRANSPARENT, 10));
                    Glyph g = new Glyph("search", muted);
                    g.setGlyphSize(16);
                    rowItem.addView(g, sized(28, 28));
                    TextView txt = single(suggestion, 15, ink, false);
                    txt.setPadding(dp(8), 0, dp(8), 0);
                    rowItem.addView(txt, weight());
                    rowItem.setOnClickListener(v -> runSearch(suggestion));
                    body.addView(rowItem, matchWrap());
                    if (i + 1 < searchSuggestions.size()) {
                        View div = new View(this);
                        div.setBackgroundColor(line);
                        body.addView(div, new LinearLayout.LayoutParams(-1, dp(1)));
                    }
                }
                return;
            }
            List<String> history = searchHistory == null ? Collections.emptyList() : searchHistory.all();
            if (!history.isEmpty()) {
                LinearLayout histHead = row();
                histHead.addView(label("搜索历史", 17, ink, true), weight());
                TextView clearAll = label("清空", 13, muted, true);
                clearAll.setPadding(dp(10), dp(6), dp(4), dp(6));
                clearAll.setOnClickListener(v -> {
                    searchHistory.clear();
                    render();
                });
                histHead.addView(clearAll);
                body.addView(histHead, matchWrap());
                gap(body, 10);
                addWrappedHistoryChips(body, history);
                gap(body, 22);
            }
            List<Catalog.Song> recent = playback == null || playback.history() == null
                    ? Collections.emptyList() : playback.history().all();
            if (!recent.isEmpty()) {
                LinearLayout recHead = row();
                recHead.setGravity(Gravity.CENTER_VERTICAL);
                recHead.addView(label("最近播放", 17, ink, true), weight());
                TextView recAll = label("全部 " + recent.size() + " 首", 12.5f, accent, true);
                recAll.setPadding(dp(8), dp(4), dp(2), dp(4));
                recAll.setOnClickListener(v -> showRecentHistorySheet());
                recHead.addView(recAll);
                body.addView(recHead, matchWrap());
                gap(body, 10);
                HorizontalScrollView recScroll = edgeScroll();
                LinearLayout recRow = row();
                int count = Math.min(recent.size(), 10);
                for (int i = 0; i < count; i++) {
                    final int idx = i;
                    Catalog.Track t = recent.get(i).first();
                    LinearLayout tile = column();
                    FrameLayout art = artwork(10);
                    setArtwork((ImageView) art.getChildAt(1), CoverArt.Thumbnail.forSong(t));
                    tile.addView(art, sized(80, 80));
                    gap(tile, 6);
                    tile.addView(single(t.title(), 12, ink, true), sized(80, -2));
                    tile.setOnClickListener(v -> play(recent, idx, PlaybackOrder.Mode.SEQUENTIAL));
                    LinearLayout.LayoutParams lp = sized(80, -2);
                    if (i > 0) lp.leftMargin = dp(10);
                    recRow.addView(tile, lp);
                }
                recScroll.addView(recRow, new android.widget.FrameLayout.LayoutParams(-2, -2));
                addEdgeScroll(recScroll);
                gap(body, 22);
            }

            body.addView(label("快捷发现", 17, ink, true));
            gap(body, 10);
            ensureHotSearchTerms();
            List<String> quickTerms = hotSearchTerms.isEmpty() ? seedHotTermsFromCache() : hotSearchTerms;
            if (quickTerms.isEmpty() && hotSearchLoading) {
                showLoading("正在获取全网热门歌曲…");
            } else {
                FlowWrapLayout flow = new FlowWrapLayout(this, dp(8), dp(8));
                int maxQuick = Math.min(quickTerms.size(), 9);
                for (int qi = 0; qi < maxQuick; qi++) {
                    String term = quickTerms.get(qi);
                    TextView chip = single(term, 13, ink, false);
                    chip.setPadding(dp(13), dp(7), dp(13), dp(7));
                    chip.setBackground(shape(theme.inputBg, 99));
                    chip.setOnClickListener(v -> runSearch(term));
                    flow.addView(chip, new android.view.ViewGroup.LayoutParams(-2, -2));
                }
                body.addView(flow, matchWrap());
            }

            // Spotify-inspired 2-column restrained Morandi category browse grid
            gap(body, 22);
            body.addView(label("分类探索", 17, ink, true));
            gap(body, 10);
            String[][] categories = {
                    {"抖音热歌", "抖音热歌", "0xFF8C4A3E"},
                    {"华语流行", "华语经典流行", "0xFF3E6B63"},
                    {"欧美金曲", "欧美热歌", "0xFF475B73"},
                    {"日韩精选", "韩语热歌", "0xFF7B576A"},
                    {"民谣轻音", "华语民谣", "0xFF7A6344"},
                    {"纯音乐", "纯音乐 轻音乐", "0xFF4F5D66"}
            };
            for (int rowIdx = 0; rowIdx < categories.length; rowIdx += 2) {
                LinearLayout gridRow = row();
                for (int col = 0; col < 2; col++) {
                    if (col > 0) gridRow.addView(new View(this), sized(10, 1));
                    String[] cat = categories[rowIdx + col];
                    int cardColor = (int) Long.parseLong(cat[2].substring(2), 16);
                    FrameLayout card = new FrameLayout(this);
                    card.setBackground(shape(cardColor, 14));
                    card.setClipToOutline(true);
                    card.setClipChildren(true);
                    TextView catTitle = single(cat[0], 15, 0xF5FFFFFF, true);
                    FrameLayout.LayoutParams tLp = new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.TOP);
                    tLp.leftMargin = dp(12);
                    tLp.topMargin = dp(12);
                    card.addView(catTitle, tLp);
                    View tilted = new View(this);
                    tilted.setBackground(outline(0x38FFFFFF, 8, 0x48FFFFFF));
                    tilted.setRotation(22f);
                    tilted.setTranslationX(dp(8));
                    tilted.setTranslationY(dp(10));
                    card.addView(tilted, new FrameLayout.LayoutParams(dp(54), dp(54), Gravity.END | Gravity.BOTTOM));
                    card.setOnClickListener(v -> openCategory(cat[0], cat[1], cardColor));
                    gridRow.addView(card, new LinearLayout.LayoutParams(0, dp(82), 1));
                }
                body.addView(gridRow, matchWrap());
                if (rowIdx + 2 < categories.length) gap(body, 10);
            }
            return;
        }
        boolean foundPlaylists = !playlistResults.isEmpty();
        if (!loading && !playlistsLoading && results.isEmpty() && !foundPlaylists && offlineSources.isEmpty()
                && !playlistSearchUnavailable && nextSongPages.isEmpty() && nextPlaylistPages.isEmpty()) {
            empty("search", "没有找到匹配的歌曲或歌单", "试试更短的关键词。");
            return;
        }

        // Platform filter chips (top bar) + live "搜索中…" indicator while streaming
        HorizontalScrollView platScroll = new HorizontalScrollView(this);
        platScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout platBar = row();
        platBar.setGravity(Gravity.CENTER_VERTICAL);
        List<String> enabledPlats = SourcePreferences.enabledPlatforms(this);
        List<String> platOptions = new ArrayList<>();
        platOptions.add("");
        platOptions.addAll(enabledPlats);
        for (int p = 0; p < platOptions.size(); p++) {
            final String platKey = platOptions.get(p);
            boolean active = platKey.equals(searchPlatformFilter);
            String labelTxt = platKey.isEmpty() ? "全部平台" : SourcePreferences.shortName(platKey);
            TextView chipView = single(labelTxt, 12.5f, active ? onAccent : ink, active);
            chipView.setPadding(dp(13), dp(6), dp(13), dp(6));
            chipView.setBackground(active ? shape(accent, 99) : shape(theme.inputBg, 99));
            chipView.setOnClickListener(v -> {
                if (!platKey.equals(searchPlatformFilter)) {
                    searchPlatformFilter = platKey;
                    render();
                }
            });
            LinearLayout.LayoutParams lp = sized(-2, -2);
            if (p > 0) lp.leftMargin = dp(8);
            platBar.addView(chipView, lp);
        }
        if (loading || playlistsLoading) {
            TextView searchingTag = single("搜索中…", 11.5f, accent, true);
            searchingTag.setPadding(dp(10), dp(5), dp(10), dp(5));
            searchingTag.setBackground(shape(soft, 99));
            LinearLayout.LayoutParams sLp = sized(-2, -2);
            sLp.leftMargin = dp(10);
            platBar.addView(searchingTag, sLp);
        }
        platScroll.addView(platBar, new FrameLayout.LayoutParams(-2, -2));
        body.addView(platScroll, matchWrap());
        gap(body, 10);

        // Spotify-style Group Filter Tabs: 全部 / 单曲 / 歌手 / 歌单
        LinearLayout filterBar = row();
        filterBar.setGravity(Gravity.CENTER_VERTICAL);
        String[] filterLabels = {"全部", "单曲", "歌手", "歌单"};
        if (searchFilter >= filterLabels.length) searchFilter = 0;
        for (int f = 0; f < filterLabels.length; f++) {
            final int filterIdx = f;
            boolean active = searchFilter == f;
            LinearLayout tabWrap = column();
            tabWrap.setGravity(Gravity.CENTER_HORIZONTAL);
            tabWrap.setPadding(dp(4), dp(4), dp(4), dp(4));
            TextView pillView = label(filterLabels[f], 14, active ? ink : muted, active);
            pillView.setGravity(Gravity.CENTER);
            pillView.setSingleLine(true);
            tabWrap.addView(pillView, new LinearLayout.LayoutParams(-2, -2));
            View under = new View(this);
            under.setBackground(shape(active ? accent : Color.TRANSPARENT, 99));
            LinearLayout.LayoutParams uLp = sized(20, 2);
            uLp.topMargin = dp(4);
            tabWrap.addView(under, uLp);
            tabWrap.setOnClickListener(v -> {
                if (searchFilter != filterIdx) {
                    searchFilter = filterIdx;
                    render();
                }
            });
            filterBar.addView(tabWrap, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        body.addView(filterBar, matchWrap());
        gap(body, 14);

        // Apply platform filter to songs and playlists
        List<Catalog.Song> filteredSongs = filterSearchSongs();
        List<RemotePlaylists.Listing> filteredPlaylists = new ArrayList<>();
        for (RemotePlaylists.Listing pl : playlistResults) {
            if (searchPlatformFilter.isEmpty() || searchPlatformFilter.equals(pl.platform())) {
                filteredPlaylists.add(pl);
            }
        }
        // Extract unique artists from filtered songs
        java.util.LinkedHashMap<String, Catalog.Track> artistMap = new java.util.LinkedHashMap<>();
        for (Catalog.Song s : filteredSongs) {
            Catalog.Track t = s.first();
            if (!t.artist().isEmpty()) {
                for (String a : t.artist().split("[,/&、]")) {
                    String cleanA = a.trim();
                    if (!cleanA.isEmpty() && !artistMap.containsKey(cleanA)) artistMap.put(cleanA, t);
                }
            }
        }

        // Spotify-style "最佳结果" vertical editorial highlight card in "全部" tab
        if (searchFilter == 0 && !filteredSongs.isEmpty()) {
            Catalog.Song topSong = filteredSongs.get(0);
            Catalog.Track topTrack = SourcePreferences.preferredTrack(this, topSong);
            body.addView(label("最佳结果", 18, ink, true));
            gap(body, 10);
            FrameLayout topCard = new FrameLayout(this);
            topCard.setBackground(shape(surface, 18));
            topCard.setElevation(dp(3));
            topCard.setPadding(dp(16), dp(16), dp(16), dp(16));
            LinearLayout topCol = column();
            FrameLayout topCover = artwork(12);
            setArtwork((ImageView) topCover.getChildAt(1), CoverArt.Thumbnail.forSong(topSong));
            topCol.addView(topCover, sized(76, 76));
            gap(topCol, 12);
            TextView topTitle = single(topTrack.title(), 20, ink, true);
            topTitle.setPadding(0, 0, dp(56), 0);
            topCol.addView(topTitle, matchWrap());
            gap(topCol, 4);
            List<String> plats = songPlatformNames(topSong);
            String topSub = "单曲 · " + (topTrack.artist().isEmpty() ? "" : topTrack.artist() + " · ")
                    + String.join(" / ", plats);
            TextView topMetaView = single(topSub, 12.5f, muted, false);
            topMetaView.setPadding(0, 0, dp(56), 0);
            topCol.addView(topMetaView, matchWrap());
            topCard.addView(topCol, new FrameLayout.LayoutParams(-1, -2));
            Glyph topPlay = icon("play", "立即播放", onAccent, () -> play(filteredSongs, 0, PlaybackOrder.Mode.SEQUENTIAL));
            topPlay.setGlyphSize(18);
            topPlay.setBackground(ripple(accent, 99));
            topPlay.setElevation(dp(6));
            topCard.addView(topPlay, new FrameLayout.LayoutParams(dp(46), dp(46), Gravity.END | Gravity.BOTTOM));
            topCard.setOnClickListener(v -> play(filteredSongs, 0, PlaybackOrder.Mode.SEQUENTIAL));
            body.addView(topCard, matchWrap());
            gap(body, 20);
        }

        // 单曲
        if (searchFilter == 0 || searchFilter == 1) {
            LinearLayout songHead = row();
            songHead.setGravity(Gravity.CENTER_VERTICAL);
            songHead.addView(label("单曲", 18, ink, true), weight());
            if (searchFilter == 0 && filteredSongs.size() > 6) {
                TextView allSongs = label("全部 " + filteredSongs.size() + " 首", 12.5f, accent, true);
                allSongs.setPadding(dp(8), dp(4), dp(2), dp(4));
                allSongs.setOnClickListener(v -> { searchFilter = 1; render(); });
                songHead.addView(allSongs);
            }
            body.addView(songHead, matchWrap());
            gap(body, 6);
            if (!offlineSources.isEmpty()) {
                body.addView(label(String.join("、", offlineSources) + "暂时无法连接", 12.5f, muted, false));
                gap(body, 8);
            }
            if (!filteredSongs.isEmpty()) {
                if (searchFilter == 1 && filteredSongs.size() <= 80) {
                    searchSongsContainer = column();
                    body.addView(searchSongsContainer, matchWrap());
                    songsIntoOffset(searchSongsContainer, filteredSongs, null, PlaybackOrder.Mode.SEQUENTIAL,
                            null, filteredSongs, paper, 0);
                    searchSongsRenderedCount = filteredSongs.size();
                    searchSongsFilterSignature = searchQuery + "|" + searchPlatformFilter;
                } else {
                    List<Catalog.Song> shown = (searchFilter == 0 && filteredSongs.size() > 6)
                            ? filteredSongs.subList(0, 6) : filteredSongs;
                    songs(shown, null, PlaybackOrder.Mode.SEQUENTIAL, null, filteredSongs);
                }
            }
            if (loading && filteredSongs.isEmpty()) showLoading("正在并行搜索多平台曲库…");
            else if (!loading && filteredSongs.isEmpty()) {
                gap(body, 10);
                body.addView(label("没有找到匹配的单曲", 14, muted, false));
            }
            if (!loading && songPagingFailed && !nextSongPages.isEmpty()) {
                body.addView(actionRow("重试加载歌曲", () -> searchSongs(searchQuery, searchGeneration, true)), sized(-1, 48));
            }
        }

        // 歌手
        if ((searchFilter == 0 && !artistMap.isEmpty()) || searchFilter == 2) {
            if (searchFilter == 0) {
                gap(body, 20);
                body.addView(label("歌手", 18, ink, true));
                gap(body, 10);
            }
            if (artistMap.isEmpty()) {
                body.addView(label("暂无匹配歌手", 14, muted, false));
            } else if (searchFilter == 2) {
                // Full vertical artist list for dedicated 歌手 tab
                for (Map.Entry<String, Catalog.Track> ae : artistMap.entrySet()) {
                    String artistName = ae.getKey();
                    LinearLayout item = row();
                    item.setGravity(Gravity.CENTER_VERTICAL);
                    item.setPadding(dp(4), dp(8), dp(4), dp(8));
                    item.setBackground(ripple(Color.TRANSPARENT, 14));
                    FrameLayout avatar = artwork(99);
                    setArtwork((ImageView) avatar.getChildAt(1), CoverArt.Thumbnail.forSong(ae.getValue()));
                    item.addView(avatar, sized(52, 52));
                    LinearLayout meta = column();
                    meta.setPadding(dp(12), 0, dp(8), 0);
                    meta.addView(single(artistName, 15.5f, ink, true));
                    gap(meta, 2);
                    meta.addView(single("歌手 · 点此查看热门曲目", 12, muted, false));
                    item.addView(meta, weight());
                    item.addView(new Glyph("forward", muted), sized(26, 26));
                    item.setOnClickListener(v -> showArtistSheet(artistName));
                    body.addView(item, matchWrap());
                    gap(body, 2);
                }
            } else {
                HorizontalScrollView artistScroll = edgeScroll();
                LinearLayout artistRow = row();
                int idx = 0;
                for (Map.Entry<String, Catalog.Track> ae : artistMap.entrySet()) {
                    if (idx >= 8) break;
                    String artistName = ae.getKey();
                    LinearLayout tile = column();
                    tile.setGravity(Gravity.CENTER_HORIZONTAL);
                    FrameLayout avatar = artwork(99);
                    setArtwork((ImageView) avatar.getChildAt(1), CoverArt.Thumbnail.forSong(ae.getValue()));
                    tile.addView(avatar, sized(72, 72));
                    gap(tile, 6);
                    TextView aLabel = single(artistName, 12.5f, ink, true);
                    aLabel.setGravity(Gravity.CENTER);
                    tile.addView(aLabel, sized(76, -2));
                    tile.setOnClickListener(v -> showArtistSheet(artistName));
                    LinearLayout.LayoutParams lp = sized(76, -2);
                    if (idx > 0) lp.leftMargin = dp(12);
                    artistRow.addView(tile, lp);
                    idx++;
                }
                artistScroll.addView(artistRow, new FrameLayout.LayoutParams(-2, -2));
                addEdgeScroll(artistScroll);
            }
        }

        // 歌单
        if (searchFilter == 0 || searchFilter == 3) {
            if (searchFilter == 0 && (!filteredSongs.isEmpty() || loading)) gap(body, 20);
            if (!filteredPlaylists.isEmpty()) {
                if (searchFilter == 3) {
                    // 2-column vertical pure square cover grid for dedicated 歌单 tab
                    List<View> plTiles = new ArrayList<>();
                    for (RemotePlaylists.Listing pl : filteredPlaylists) {
                        String sub = SourcePreferences.shortName(pl.platform())
                                + (pl.count() > 0 ? " · " + pl.count() + " 首" : "");
                        plTiles.add(discoveryTile(pl.title(), sub, pl.artwork(), () -> openRemotePlaylist(pl)));
                    }
                    discoveryGrid(plTiles);
                } else {
                    renderPlaylistSearch(filteredPlaylists);
                }
            }
            if (playlistsLoading && filteredPlaylists.isEmpty()) showLoading("正在查找歌单…");
            else if (playlistSearchUnavailable) {
                body.addView(label("歌单搜索暂时不可用", 13, muted, false));
                gap(body, 8);
            } else if (searchFilter == 3 && filteredPlaylists.isEmpty()) {
                gap(body, 12);
                body.addView(label("没有找到相关歌单", 14, muted, false));
            }
            if (!playlistsLoading && playlistSearchUnavailable && !nextPlaylistPages.isEmpty()) {
                body.addView(actionRow("重试歌单搜索",
                        () -> searchPlaylists(searchQuery, searchGeneration, true)), sized(-1, 44));
                gap(body, 10);
            }
        }
    }

    private void renderPlaylistSearch(List<RemotePlaylists.Listing> lists) {
        LinearLayout heading = row();
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(label("相关歌单", 18, ink, true), weight());
        if (lists.size() > 12) {
            TextView more = label(getString(R.string.playlist_results_all, lists.size()), 12.5f, accent, true);
            more.setPadding(dp(8), dp(6), dp(2), dp(6));
            more.setOnClickListener(v -> showPlaylistResults(lists));
            heading.addView(more);
        }
        body.addView(heading, matchWrap());
        gap(body, 11);
        HorizontalScrollView strip = edgeScroll();
        LinearLayout items = row();
        for (int i = 0; i < Math.min(lists.size(), 12); i++) {
            RemotePlaylists.Listing list = lists.get(i);
            LinearLayout tile = column();
            FrameLayout cover = artwork(12);
            setArtwork((ImageView) cover.getChildAt(1), list.artwork());
            tile.addView(cover, sized(118, 118));
            gap(tile, 7);
            TextView name = label(list.title(), 13, ink, true);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            tile.addView(name, matchWrap());
            gap(tile, 2);
            tile.addView(single(SourcePreferences.shortName(list.platform()), 11.5f, muted, false));
            tile.setContentDescription(list.title() + "，" + list.platform() + "歌单");
            tile.setOnClickListener(view -> openRemotePlaylist(list));
            LinearLayout.LayoutParams bounds = sized(118, -2);
            if (i > 0) bounds.leftMargin = dp(12);
            items.addView(tile, bounds);
        }
        strip.addView(items, new FrameLayout.LayoutParams(-2, -2));
        addEdgeScroll(strip);
        gap(body, 18);
    }

    private void showPlaylistResults(List<RemotePlaylists.Listing> lists) {
        showSheet("匹配的歌单", (dialog, content) -> {
            for (RemotePlaylists.Listing list : lists) {
                content.addView(sheetRow("queue", list.title(), list.platform(), false, () -> {
                    dialog.dismiss();
                    openRemotePlaylist(list);
                }), matchWrap());
            }
        });
    }

    private void openRemotePlaylist(RemotePlaylists.Listing list) {
        searchScroll = pageScroll.getScrollY();
        pageScroll.scrollTo(0, 0);
        loadRemotePlaylist(list);
    }

    private void loadRemotePlaylist(RemotePlaylists.Listing list) {
        activeRemoteList = list;
        remoteTracks = null;
        remoteListFailed = false;
        int generation = ++remoteListGeneration;
        if (remoteListTask != null) remoteListTask.cancel(true);
        render();
        remoteListTask = tasks.submit(() -> {
            List<Catalog.Song> songs;
            try { songs = RemotePlaylists.tracks(list); }
            catch (Exception unavailable) { songs = null; }
            List<Catalog.Song> loaded = songs;
            runOnUiThread(() -> {
                if (generation != remoteListGeneration || isDestroyed()) return;
                remoteTracks = loaded;
                remoteListFailed = loaded == null;
                if (page == Page.DISCOVER_PLAYLIST) renderKeepingScroll();
                else if (tab == Tab.SEARCH) refreshBrowse();
            });
        });
    }

    private void closeRemotePlaylist() {
        activeRemoteList = null;
        remoteListGeneration++;
        if (remoteListTask != null) remoteListTask.cancel(true);
    }

    private void renderRemotePlaylist() {
        RemotePlaylists.Listing list = activeRemoteList;
        boolean saved = savedRemotePlaylists != null && savedRemotePlaylists.contains(list);
        Glyph favListBtn = icon(saved ? "heart-fill" : "heart", saved ? "取消收藏歌单" : "收藏歌单",
                saved ? dangerColor : ink, () -> {
                    if (savedRemotePlaylists == null || list == null) return;
                    boolean nowSaved = savedRemotePlaylists.toggle(list);
                    Toast.makeText(this, nowSaved ? "已收藏到我的歌单" : "已取消收藏歌单", Toast.LENGTH_SHORT).show();
                    if (tab == Tab.MINE) browseDirty = true;
                    renderKeepingScroll();
                });
        setSubHeader("歌单", favListBtn);
        FrameLayout cover = artwork(16);
        cover.setElevation(dp(10));
        setArtwork((ImageView) cover.getChildAt(1), list.artwork());
        addImmersiveHero(cover, list.title(), list.platform() + (list.count() > 0 ? " · " + list.count() + " 首" : ""));
        if (remoteListFailed) {
            empty("note", "歌单暂时无法加载", "检查网络后重试。");
            body.addView(actionRow("重试", () -> loadRemotePlaylist(list)), sized(-1, 48));
            return;
        }
        if (remoteTracks == null) {
            showLoading("正在加载曲目…");
            return;
        }
        List<Catalog.Song> playable = available(remoteTracks);
        if (remoteTracks.isEmpty()) {
            empty("note", "歌单暂无曲目", "可以试试其他平台的歌单。");
            return;
        }
        addDualPlayActions(playable, () -> play(playable, 0, PlaybackOrder.Mode.SEQUENTIAL),
                () -> play(playable, new Random().nextInt(playable.size()), PlaybackOrder.Mode.SHUFFLE));
        if (list.count() > RemotePlaylists.TRACK_LIMIT) {
            gap(body, 6);
            body.addView(label("显示前 200 首曲目", 12, muted, false));
        }
        gap(body, 10);
        songs(remoteTracks);
    }

    private void openCategory(String title, String query, int color) {
        activeCategoryTitle = title;
        activeCategoryQuery = query;
        activeCategoryColor = color;
        categorySongs = Collections.emptyList();
        categoryLoading = true;
        int gen = ++categoryGeneration;
        enter(Page.CATEGORY);
        List<String> priority = SourcePreferences.enabledPlatforms(this);
        java.util.concurrent.atomic.AtomicInteger remaining = new java.util.concurrent.atomic.AtomicInteger(priority.size());
        for (String plat : priority) {
            providers.execute(() -> {
                Catalog.Page<Catalog.Track> reply = null;
                try {
                    reply = ChineseSources.search(plat, query, 1);
                } catch (Exception ignored) {}
                final Catalog.Page<Catalog.Track> found = reply;
                boolean done = remaining.decrementAndGet() == 0;
                runOnUiThread(() -> {
                    if (isDestroyed() || gen != categoryGeneration) return;
                    if (found != null && !found.items().isEmpty()) {
                        categorySongs = Catalog.appendMerge(categorySongs, found.items(), priority);
                    }
                    if (done) categoryLoading = false;
                    if (page == Page.CATEGORY) renderKeepingScroll();
                });
            });
        }
    }

    private void renderCategoryPage() {
        setSubHeader(activeCategoryTitle, null);
        int baseColor = activeCategoryColor == 0 ? accent : activeCategoryColor;
        int darkTone = Color.rgb(
                Math.max(16, (int) (Color.red(baseColor) * 0.45f)),
                Math.max(16, (int) (Color.green(baseColor) * 0.45f)),
                Math.max(20, (int) (Color.blue(baseColor) * 0.45f)));
        FrameLayout banner = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{baseColor, darkTone});
        bg.setCornerRadius(dp(18));
        banner.setBackground(bg);
        banner.setPadding(dp(18), dp(20), dp(18), dp(20));
        LinearLayout meta = column();
        meta.addView(single("分类精选 · 多平台聚合", 11.5f, 0xCCFFFFFF, true));
        gap(meta, 6);
        meta.addView(single(activeCategoryTitle, 24, 0xFFFFFFFF, true));
        gap(meta, 4);
        String sub = categoryLoading && categorySongs.isEmpty() ? "正在加载精选曲目…"
                : (categorySongs.size() + " 首曲目" + (categoryLoading ? " · 持续加载中…" : ""));
        meta.addView(single(sub, 12.5f, 0xCCFFFFFF, false));
        banner.addView(meta, new FrameLayout.LayoutParams(-1, -2));
        body.addView(banner, matchWrap());
        gap(body, 14);

        List<Catalog.Song> playable = available(categorySongs);
        addDualPlayActions(playable,
                () -> play(playable, 0, PlaybackOrder.Mode.SEQUENTIAL),
                () -> play(playable, new Random().nextInt(playable.size()), PlaybackOrder.Mode.SHUFFLE));
        gap(body, 12);
        if (categoryLoading && categorySongs.isEmpty()) {
            showLoading("正在加载「" + activeCategoryTitle + "」…");
        } else if (categorySongs.isEmpty()) {
            empty("note", "暂无推荐曲目", "请稍后再试。");
        } else {
            songs(categorySongs);
        }
    }

    private void renderFavoritesPage() {
        setSubHeader("我喜欢的音乐", null);
        FrameLayout cover = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xffd94338, 0xff7a223a});
        bg.setCornerRadius(dp(18));
        cover.setBackground(bg);
        cover.setElevation(dp(10));
        Glyph heart = new Glyph("heart-fill", 0xF5FFFFFF);
        heart.setGlyphSize(52);
        cover.addView(heart, new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER));
        addImmersiveHero(cover, "我喜欢的音乐", favorites.size() + " 首收藏");
        if (favorites.isEmpty()) {
            empty("heart", "还没有收藏", "在播放页或歌曲菜单中点亮心形即可收藏。");
            return;
        }
        List<Catalog.Song> playable = available(favorites);
        addDualPlayActions(playable, () -> play(playable, 0, PlaybackOrder.Mode.SEQUENTIAL),
                () -> play(playable, new Random().nextInt(playable.size()), PlaybackOrder.Mode.SHUFFLE));
        gap(body, 12);
        renderFilterableSongs("favorites", favorites, null);
    }

    private void addImmersiveHero(View cover, String title, String subtitle) {
        LinearLayout hero = column();
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable glow = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{soft, Color.TRANSPARENT});
        glow.setCornerRadius(dp(20));
        hero.setBackground(glow);
        hero.setPadding(dp(14), dp(14), dp(14), dp(16));
        LinearLayout.LayoutParams covLp = sized(164, 164);
        covLp.gravity = Gravity.CENTER_HORIZONTAL;
        hero.addView(cover, covLp);
        gap(hero, 14);
        TextView t = label(title, 21, ink, true);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        hero.addView(t, matchWrap());
        gap(hero, 5);
        TextView s = single(subtitle, 13, muted, false);
        s.setGravity(Gravity.CENTER);
        hero.addView(s, matchWrap());
        body.addView(hero, matchWrap());
        gap(body, 10);
    }

    private void addDualPlayActions(List<Catalog.Song> playable, Runnable onPlay, Runnable onShuffle) {
        boolean ready = playable != null && !playable.isEmpty();
        LinearLayout rowActions = row();
        LinearLayout playBtn = row();
        playBtn.setGravity(Gravity.CENTER);
        playBtn.setBackground(ripple(ready ? accent : panelMuted, 14));
        Glyph playIcon = new Glyph("play", ready ? onAccent : muted);
        playIcon.setGlyphSize(16);
        playBtn.addView(playIcon, sized(20, 20));
        TextView playTxt = single("播放", 14.5f, ready ? onAccent : muted, true);
        playTxt.setPadding(dp(6), 0, 0, 0);
        playBtn.addView(playTxt);
        playBtn.setEnabled(ready);
        if (ready) playBtn.setOnClickListener(v -> onPlay.run());
        rowActions.addView(playBtn, new LinearLayout.LayoutParams(0, dp(46), 1));

        rowActions.addView(new View(this), sized(12, 1));

        LinearLayout shufBtn = row();
        shufBtn.setGravity(Gravity.CENTER);
        shufBtn.setBackground(ripple(panelMuted, 14));
        Glyph shufIcon = new Glyph("shuffle", ready ? accent : muted);
        shufIcon.setGlyphSize(16);
        shufBtn.addView(shufIcon, sized(20, 20));
        TextView shufTxt = single("随机播放", 14.5f, ready ? ink : muted, true);
        shufTxt.setPadding(dp(6), 0, 0, 0);
        shufBtn.addView(shufTxt);
        shufBtn.setEnabled(ready);
        if (ready) shufBtn.setOnClickListener(v -> onShuffle.run());
        rowActions.addView(shufBtn, new LinearLayout.LayoutParams(0, dp(46), 1));
        body.addView(rowActions, matchWrap());
    }

    private void setPrimaryHeader(String title) {
        header.removeAllViews();
        TextView name = label(title, 28, ink, true);
        FrameLayout.LayoutParams bounds = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL);
        bounds.leftMargin = dp(20);
        header.addView(name, bounds);

        LinearLayout right = row();
        right.setGravity(Gravity.CENTER_VERTICAL);

        if (tab == Tab.MINE) {
            Glyph gearBtn = icon("gear", "设置", ink, () -> enter(Page.APPEARANCE));
            gearBtn.setGlyphSize(20);
            gearBtn.setBackground(outline(theme.glassBg, 99, theme.glassStroke));
            attachPressSpring(gearBtn);
            right.addView(gearBtn, sized(40, 40));
        } else if (tab == Tab.DISCOVER) {
            globalOutputPill = buildOutputPill(false);
            globalOutputPillDot = globalOutputPill.getChildAt(0);
            globalOutputPillLabel = (TextView) globalOutputPill.getChildAt(1);
            syncOutputPill(globalOutputPill, globalOutputPillDot, globalOutputPillLabel, false);
            right.addView(globalOutputPill, sized(-2, 34));
        }
        FrameLayout.LayoutParams edge = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL);
        edge.rightMargin = dp(18);
        header.addView(right, edge);
    }

    private LinearLayout buildOutputPill(boolean forPlayer) {
        LinearLayout pill = row();
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(11), 0, dp(11), 0);
        View dot = new View(this);
        dot.setBackground(shape(accent, 99));
        LinearLayout.LayoutParams dotBounds = sized(7, 7);
        dotBounds.rightMargin = dp(6);
        pill.addView(dot, dotBounds);
        TextView labelView = single(forPlayer ? "本机播放" : "本机", 12, ink, true);
        labelView.setMaxWidth(dp(120));
        pill.addView(labelView);
        pill.setContentDescription("选择播放设备");
        pill.setOnClickListener(v -> showOutputs());
        return pill;
    }

    private void syncOutputPill(LinearLayout pill, View dot, TextView textView, boolean forPlayer) {
        if (pill == null || dot == null || textView == null) return;
        Renderer.Device output = now == null ? null : now.output();
        boolean casting = output != null;
        if (forPlayer) {
            pill.setBackground(outline(0x24FFFFFF, 99, casting ? 0x80F2C478 : 0x36FFFFFF));
            dot.setBackground(shape(casting ? 0xFFF2C478 : 0xE6FFFFFF, 99));
            textView.setTextColor(0xF5FFFFFF);
        } else {
            pill.setBackground(outline(casting ? sonosSoft : theme.glassBg, 99, casting ? sonosColor : theme.glassStroke));
            dot.setBackground(shape(casting ? sonosColor : accent, 99));
            textView.setTextColor(casting ? sonosColor : ink);
        }
        if (casting) {
            String name = output.name();
            if (!forPlayer && now != null && now.volume() >= 0) {
                textView.setText(name + " · " + now.volume() + "%");
            } else {
                textView.setText(name);
            }
        } else {
            textView.setText(forPlayer ? "本机播放" : "本机");
        }
    }

    private void fetchSearchSuggestions() {
        String q = suggestQuery;
        if (q == null || q.isEmpty()) return;
        providers.execute(() -> {
            List<String> list = ChineseSources.suggest(q);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || requested || !q.equals(suggestQuery)) return;
                searchSuggestions = list;
                if (page == Page.MAIN && tab == Tab.SEARCH) render();
            });
        });
    }

    private void addWrappedHistoryChips(LinearLayout parent, List<String> history) {
        FlowWrapLayout flow = new FlowWrapLayout(this, dp(8), dp(8));
        for (String term : history) {
            LinearLayout chip = row();
            chip.setBackground(shape(theme.inputBg, 99));
            chip.setPadding(dp(12), 0, dp(4), 0);
            TextView word = single(term, 13, ink, false);
            word.setMaxWidth(dp(160));
            word.setPadding(0, dp(7), dp(4), dp(7));
            word.setOnClickListener(v -> runSearch(term));
            chip.addView(word);
            Glyph del = icon("close", "删除历史 " + term, muted, () -> {
                searchHistory.remove(term);
                render();
            });
            del.setGlyphSize(13);
            chip.addView(del, sized(28, 32));
            flow.addView(chip, new android.view.ViewGroup.LayoutParams(-2, dp(34)));
        }
        parent.addView(flow, matchWrap());
    }

    private List<String> seedHotTermsFromCache() {
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        for (Charts.Platform p : Charts.PLATFORMS) {
            if (p.charts().isEmpty()) continue;
            ChartCache cached = chartCache.get(p.charts().get(0));
            if (cached == null) continue;
            int added = 0;
            for (Charts.Entry e : cached.entries()) {
                String clean = cleanHotTitle(e.song().first().title());
                if (!clean.isEmpty() && seen.add(clean) && ++added >= 5) break;
            }
        }
        return new ArrayList<>(seen);
    }

    private void ensureHotSearchTerms() {
        long nowMs = SystemClock.elapsedRealtime();
        if (hotSearchLoading || (!hotSearchTerms.isEmpty() && nowMs - hotSearchLoadedAt < 10 * 60_000L)) return;
        hotSearchLoading = true;
        tasks.execute(() -> {
            List<Future<List<String>>> futures = new ArrayList<>();
            for (Charts.Platform platform : Charts.PLATFORMS) {
                if (platform.charts().isEmpty()) continue;
                Charts.Chart topChart = platform.charts().get(0);
                futures.add(providers.submit(() -> {
                    List<String> top = new ArrayList<>();
                    ChartCache cached = chartCache.get(topChart);
                    List<Charts.Entry> entries;
                    if (cached != null && !cached.entries().isEmpty()) {
                        entries = cached.entries();
                    } else {
                        try {
                            entries = Charts.page(topChart, 1).items();
                        } catch (Exception ignored) {
                            entries = Collections.emptyList();
                        }
                    }
                    for (Charts.Entry entry : entries) {
                        String clean = cleanHotTitle(entry.song().first().title());
                        if (!clean.isEmpty() && !top.contains(clean)) {
                            top.add(clean);
                            if (top.size() >= 5) break;
                        }
                    }
                    return top;
                }));
            }
            java.util.LinkedHashSet<String> merged = new java.util.LinkedHashSet<>();
            for (Future<List<String>> f : futures) {
                try { merged.addAll(f.get(4, java.util.concurrent.TimeUnit.SECONDS)); }
                catch (Exception ignored) {}
            }
            List<String> result = new ArrayList<>(merged);
            runOnUiThread(() -> {
                hotSearchLoading = false;
                if (isDestroyed() || isFinishing()) return;
                if (!result.isEmpty()) {
                    hotSearchTerms = result;
                    hotSearchLoadedAt = SystemClock.elapsedRealtime();
                }
                if (page == Page.MAIN && tab == Tab.SEARCH && !requested) render();
            });
        });
    }

    private static String cleanHotTitle(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("\\s*[\\(（\\[【][^\\)）\\]】]*[\\)）\\]】]", "").trim();
        return cleaned.isEmpty() ? raw.trim() : cleaned;
    }

    private void setSubHeader(String title, Glyph action) {
        setSubHeader(title, action, 56);
    }

    private void setSubHeader(String title, View action, int actionWidth) {
        header.removeAllViews();
        TextView name = single(title, 17, ink, true);
        name.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams middle = new FrameLayout.LayoutParams(-1, -1);
        int edge = dp(Math.max(60, actionWidth + 8));
        middle.setMargins(edge, 0, edge, 0);
        header.addView(name, middle);
        header.addView(icon("back", "返回", ink, this::onBackPressed),
                new FrameLayout.LayoutParams(dp(56), dp(48), Gravity.START | Gravity.CENTER_VERTICAL));
        if (action != null) header.addView(action,
                new FrameLayout.LayoutParams(dp(actionWidth), dp(48), Gravity.END | Gravity.CENTER_VERTICAL));
    }

    private void enter(Page target) {
        pushPage(target);
        render();
        if (overlayLayout != null) {
            overlayLayout.animate().cancel();
            if (target == Page.PLAYER) {
                overlayLayout.setTranslationX(0f);
                overlayLayout.setTranslationY(dp(110));
                overlayLayout.setAlpha(0f);
                overlayLayout.animate().translationY(0f).alpha(1f)
                        .setDuration(280L)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(2.2f))
                        .start();
                if (playerCover != null) {
                    playerCover.setScaleX(0.92f);
                    playerCover.setScaleY(0.92f);
                    playerCover.animate().scaleX(1f).scaleY(1f)
                            .setDuration(320L)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(2f))
                            .start();
                }
            } else {
                overlayLayout.setTranslationY(0f);
                overlayLayout.setTranslationX(dp(34));
                overlayLayout.setAlpha(0.65f);
                overlayLayout.animate().translationX(0f).alpha(1f)
                        .setDuration(220L)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(2f))
                        .start();
                if (now != null && now.song() != null) {
                    syncVisibleSongRows(true);
                }
            }
        }
    }

    private void attachCardPress(View view) {
        if (view == null) return;
        view.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN ->
                        v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90L)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                case android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                        v.animate().scaleX(1f).scaleY(1f).setDuration(170L)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator(2f)).start();
                default -> {}
            }
            return false;
        });
    }

    private void dismissPlayerSmoothly() {
        if (overlayLayout == null || page != Page.PLAYER) {
            onBackPressed();
            return;
        }
        overlayLayout.animate().cancel();
        overlayLayout.animate()
                .translationY(dp(220))
                .alpha(0f)
                .setDuration(165L)
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.6f))
                .withEndAction(() -> {
                    overlayLayout.setTranslationY(0f);
                    overlayLayout.setAlpha(1f);
                    onBackPressed();
                }).start();
    }

    private void registerOriginCard(String originKey, View card, View idleIcon, PlayingEqView eq,
                                    boolean tintedStroke, int idleBgColor, int radiusDp) {
        originCardBindings.add(new OriginCardBinding(originKey, card, idleIcon, eq, tintedStroke, idleBgColor, radiusDp));
        syncOriginCard(originCardBindings.get(originCardBindings.size() - 1));
    }

    private void syncOriginCards() {
        for (OriginCardBinding b : originCardBindings) syncOriginCard(b);
    }

    private void syncOriginCard(OriginCardBinding b) {
        boolean hasTrack = now != null && now.track() != null && now.state() != PlaybackState.STATE_NONE;
        boolean matched = hasTrack && (b.originKey().equals(activeOriginKey)
                || ("roaming".equals(b.originKey()) && playback != null && playback.isRoaming()));
        boolean playing = matched && now.state() == PlaybackState.STATE_PLAYING;
        if (b.eq() != null) {
            b.eq().setVisibility(matched ? View.VISIBLE : View.GONE);
            b.eq().setPlaying(playing);
            if (!b.tintedStroke() && b.idleIcon() == null && b.card() != null && b.card() != b.eq()) {
                b.card().setVisibility(matched ? View.VISIBLE : View.GONE);
            }
        }
        if (b.idleIcon() != null) {
            b.idleIcon().setVisibility(matched ? View.GONE : View.VISIBLE);
        }
        if (b.tintedStroke() && b.card() != null) {
            b.card().setBackground(outline(b.idleBgColor(), b.radiusDp(), matched ? accent : line));
        }
    }

    private void attachPressSpring(View view) {
        if (view == null) return;
        view.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN ->
                        v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(90L)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                case android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                        v.animate().scaleX(1f).scaleY(1f).setDuration(190L)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(1.8f)).start();
                default -> {}
            }
            return false;
        });
    }

    private void pushPage(Page target) {
        cancelChartPlay();
        hideKeyboard();
        int scroll = pageScroll.getScrollY();
        if (page == Page.MAIN) browseScroll = scroll;
        pageHistory.push(new PageReturn(page, scroll));
        page = target;
        selectPageViews();
        overlayPageScroll.scrollTo(0, 0);
    }

    private void refreshBrowse() {
        if (page == Page.MAIN) renderKeepingScroll();
        else browseDirty = true;
    }

    private void renderKeepingScroll() {
        Page current = page;
        ScrollView scroller = pageScroll;
        int position = scroller.getScrollY();
        render();
        scroller.post(() -> {
            if (page == current && pageScroll == scroller) scroller.scrollTo(0, position);
        });
    }

    private void returnToBrowse() {
        page = Page.MAIN;
        dragging = false;
        playerTitle = null;
        selectPageViews();
        root.setBackgroundColor(paper);
        updateChrome();
        if (!browseRendered) {
            render();
            browsePageScroll.post(() -> {
                if (page == Page.MAIN) browsePageScroll.scrollTo(0, browseScroll);
            });
        } else if (browseDirty) {
            // Draw the retained list before applying changes received on the player or settings page.
            browsePageScroll.postOnAnimation(() -> browsePageScroll.postOnAnimation(() -> {
                if (page != Page.MAIN || !browseDirty || isDestroyed()) return;
                int currentScroll = browsePageScroll.getScrollY();
                render();
                browsePageScroll.post(() -> {
                    if (page == Page.MAIN) browsePageScroll.scrollTo(0, currentScroll);
                });
            }));
        }
    }

    private void renderSettings() {
        setSubHeader("设置", null);
        body.addView(label("显示模式", 13, muted, true));
        gap(body, 9);
        LinearLayout modeBar = row();
        modeBar.setBackground(shape(panelMuted, 99));
        modeBar.setPadding(dp(4), dp(4), dp(4), dp(4));
        modeBar.setClipToPadding(false);
        modeBar.setClipChildren(false);
        for (ThemeMode mode : ThemeMode.values()) {
            boolean selected = mode == themeMode;
            LinearLayout seg = row();
            seg.setGravity(Gravity.CENTER);
            seg.setBackground(selected ? outline(surface, 99, line) : ripple(Color.TRANSPARENT, 99));
            Glyph g = new Glyph(mode.icon, selected ? accent : muted);
            g.setGlyphSize(15);
            seg.addView(g, sized(18, 18));
            TextView t = single(mode.title, 12.5f, selected ? ink : muted, true);
            t.setPadding(dp(5), 0, 0, 0);
            seg.addView(t);
            seg.setOnClickListener(view -> {
                if (themeMode == mode) return;
                getPreferences(MODE_PRIVATE).edit().putString(THEME_KEY, mode.name()).apply();
                recreate();
            });
            modeBar.addView(seg, new LinearLayout.LayoutParams(0, dp(38), 1));
        }
        body.addView(modeBar, matchWrap());

        gap(body, 22);
        body.addView(label("投放", 13, muted, true));
        gap(body, 9);
        String dlnaSummary;
        if (savedDlnaList.isEmpty()) {
            dlnaSummary = "未保存设备 · 自动查找局域网 DLNA 设备";
        } else {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < Math.min(savedDlnaList.size(), 2); i++) names.add(savedDlnaList.get(i).name());
            String joined = String.join("、", names) + (savedDlnaList.size() > 2 ? " 等" : "");
            dlnaSummary = "已保存 " + savedDlnaList.size() + " 台 · " + joined;
        }
        LinearLayout sonos = sheetRow("cast", "DLNA 音乐投放", dlnaSummary, false, this::showSonosSetup);
        sonos.setBackground(shape(surface, 16));
        sonos.addView(new Glyph("forward", muted), sized(34, 42));
        body.addView(sonos, matchWrap());

        gap(body, 20);
        body.addView(label("来源与音质", 13, muted, true));
        gap(body, 9);
        List<String> enabledPlats = SourcePreferences.enabledPlatforms(this);
        List<String> shortNames = new ArrayList<>();
        for (String p : enabledPlats) shortNames.add(SourcePreferences.shortName(p).replace("音乐", ""));
        String sourceSummary = String.join(" > ", shortNames) + "（" + enabledPlats.size() + " 平台）";
        LinearLayout sourceMgmtRow = sheetRow("layers", "来源管理", sourceSummary, false, this::showSourcePreferencesSheet);
        sourceMgmtRow.setBackground(shape(surface, 16));
        sourceMgmtRow.addView(new Glyph("forward", muted), sized(34, 42));
        body.addView(sourceMgmtRow, matchWrap());
        gap(body, 9);
        LinearLayout qualityRow = sheetRow("wave", "默认音质与流量策略",
                QualityPreferences.summary(this), false, this::showQualitySettingsSheet);
        qualityRow.setBackground(shape(surface, 16));
        qualityRow.addView(new Glyph("forward", muted), sized(34, 42));
        body.addView(qualityRow, matchWrap());
        gap(body, 9);
        EqualizerEngine eq = playback == null ? null : playback.equalizer();
        LinearLayout eqRow = sheetRow("sliders", "音效与均衡器 (EQ)",
                eq == null ? "系统原生 5 段均衡器与低音增强" : eq.summary(), false, this::showEqualizerSheet);
        eqRow.setBackground(shape(surface, 16));
        eqRow.addView(new Glyph("forward", muted), sized(34, 42));
        body.addView(eqRow, matchWrap());
        gap(body, 9);
        String cacheSummary = "已用 " + AudioDiskCache.formatBytes(AudioDiskCache.usedBytes(this))
                + " · 上限 " + AudioDiskCache.limitLabel(AudioDiskCache.limitMb(this));
        LinearLayout cacheRow = sheetRow("storage", "边听边存缓存", cacheSummary, false, this::showCacheSettingsSheet);
        cacheRow.setBackground(shape(surface, 16));
        cacheRow.addView(new Glyph("forward", muted), sized(34, 42));
        body.addView(cacheRow, matchWrap());

        gap(body, 20);
        body.addView(label("音源扩展", 13, muted, true));
        gap(body, 9);
        int count = lxSources.all().size();
        String lxSummary = count == 0 ? "导入洛雪 JS 脚本以增强当前平台取流" : "已导入 " + count + " 个脚本 · 点此管理";
        LinearLayout sources = sheetRow("code", "洛雪自定义音源", lxSummary, false, this::showSourceManager);
        sources.setBackground(shape(surface, 16));
        sources.addView(new Glyph("forward", muted), sized(34, 42));
        body.addView(sources, matchWrap());

        gap(body, 20);
        body.addView(label("数据与备份", 13, muted, true));
        gap(body, 9);
        int savedListCount = library == null ? 0 : library.all().size();
        String backupSummary = "收藏 " + favorites.size() + " 首 · 自建歌单 " + savedListCount + " 个 · 本地 JSON 防丢";
        LinearLayout backupRow = sheetRow("backup", "数据备份与恢复", backupSummary, false, this::showBackupSheet);
        backupRow.setBackground(shape(surface, 16));
        backupRow.addView(new Glyph("forward", muted), sized(34, 42));
        body.addView(backupRow, matchWrap());
        gap(body, 9);
        int topArtistCount = tasteProfile == null ? 0 : tasteProfile.topArtists(20).size();
        int blockedCount = tasteProfile == null ? 0
                : (tasteProfile.dislikedSongs().size() + tasteProfile.dislikedArtists().size());
        String tasteSummary = topArtistCount == 0
                ? "本地听歌画像学习中 · 零云端上传"
                : "已学习 " + topArtistCount + " 位偏好歌手" + (blockedCount > 0 ? " · 已屏蔽 " + blockedCount + " 项" : "");
        LinearLayout tasteRow = sheetRow("sparkles", "口味画像与推荐管理", tasteSummary, false, this::showTasteProfileSheet);
        tasteRow.setBackground(shape(surface, 16));
        tasteRow.addView(new Glyph("forward", muted), sized(34, 42));
        body.addView(tasteRow, matchWrap());

        gap(body, 20);
        body.addView(label("后台播放", 13, muted, true));
        gap(body, 9);
        BackgroundGuide.Guide bgGuide = BackgroundGuide.forCurrentDevice();
        LinearLayout guideRow = sheetRow("device", "后台播放指南",
                bgGuide.brandLabel() + " · 防止锁屏或切桌面后被系统暂停", false, this::showBackgroundGuideSheet);
        guideRow.setBackground(shape(surface, 16));
        guideRow.addView(new Glyph("forward", muted), sized(34, 42));
        body.addView(guideRow, matchWrap());

        gap(body, 20);
        body.addView(label("关于", 13, muted, true));
        gap(body, 9);
        LinearLayout about = row();
        about.setPadding(dp(16), 0, dp(14), 0);
        about.setBackground(shape(surface, 16));
        about.addView(label("声屿音乐", 15, ink, true), weight());
        if (availableUpdate != null) {
            TextView badge = label("新版本 v" + availableUpdate.versionName(), 12, onAccent, true);
            badge.setPadding(dp(9), dp(4), dp(9), dp(4));
            badge.setBackground(shape(accent, 999));
            LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
            badgeLp.rightMargin = dp(8);
            about.addView(badge, badgeLp);
        }
        about.addView(label(checkingUpdate ? "正在检查更新…" : installedVersion(), 13, muted, false));
        about.addView(new Glyph("forward", muted), sized(26, 42));
        about.setOnClickListener(v -> {
            if (availableUpdate != null) showUpdateSheet(availableUpdate);
            else checkForUpdates(true);
        });
        body.addView(about, sized(-1, 54));
    }

    private long installedVersionCode() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
        } catch (PackageManager.NameNotFoundException ignored) {
            return 0L;
        }
    }

    private String installedVersionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName == null ? "" : info.versionName;
        } catch (PackageManager.NameNotFoundException ignored) {
            return "";
        }
    }

    private void checkForUpdates(boolean manual) {
        if (checkingUpdate) return;
        checkingUpdate = true;
        if (manual && page == Page.APPEARANCE) render();
        long currentCode = installedVersionCode();
        String currentName = installedVersionName();
        tasks.execute(() -> {
            UpdateChecker.Release found = null;
            String error = null;
            try {
                UpdateChecker.Release latest = UpdateChecker.checkLatest();
                if (latest != null && UpdateChecker.isNewer(latest.versionCode(), latest.versionName(),
                        currentCode, currentName)) {
                    found = latest;
                }
            } catch (Exception failed) {
                error = "检查更新失败，请稍后重试";
            }
            UpdateChecker.Release update = found;
            String errMsg = error;
            runOnUiThread(() -> {
                checkingUpdate = false;
                if (isDestroyed() || isFinishing()) return;
                availableUpdate = update;
                if (page == Page.APPEARANCE) render();
                if (update != null) {
                    String skipped = getPreferences(MODE_PRIVATE).getString(SKIPPED_UPDATE_KEY, "");
                    if (manual || !update.versionName().equals(skipped)) {
                        showUpdateSheet(update);
                    }
                } else if (manual) {
                    String tip = errMsg != null ? errMsg : "当前已是最新版本 (v" + currentName + ")";
                    Toast.makeText(this, tip, Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void showBackgroundGuideSheet() {
        BackgroundGuide.Guide guide = BackgroundGuide.forCurrentDevice();
        showSheet("后台播放指南", (dialog, content) -> {
            content.addView(label("已识别当前机型：" + guide.brandLabel() + "（按以下顺序设置即可稳定后台与锁屏播放）", 13, muted, false));
            gap(content, 12);
            List<String> steps = guide.steps();
            for (int i = 0; i < steps.size(); i++) {
                LinearLayout item = row();
                item.setGravity(Gravity.TOP);
                item.setPadding(dp(12), dp(11), dp(12), dp(11));
                item.setBackground(shape(panelMuted, 14));

                TextView num = label(String.valueOf(i + 1), 12, onAccent, true);
                num.setGravity(Gravity.CENTER);
                num.setBackground(shape(accent, 999));
                LinearLayout.LayoutParams numLp = new LinearLayout.LayoutParams(dp(22), dp(22));
                numLp.rightMargin = dp(10);
                numLp.topMargin = dp(1);
                item.addView(num, numLp);

                TextView stepText = label(steps.get(i), 14, ink, false);
                stepText.setLineSpacing(dp(3), 1f);
                item.addView(stepText, weight());

                content.addView(item, matchWrap());
                if (i + 1 < steps.size()) gap(content, 8);
            }
            gap(content, 18);

            LinearLayout actions = row();
            TextView ok = label("我知道了", 14, muted, true);
            ok.setGravity(Gravity.CENTER);
            ok.setBackground(outline(surface, 14, line));
            ok.setOnClickListener(v -> dialog.dismiss());
            LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
            okLp.rightMargin = dp(10);
            actions.addView(ok, okLp);

            TextView openSettings = label("前往应用信息", 14, onAccent, true);
            openSettings.setGravity(Gravity.CENTER);
            openSettings.setBackground(shape(accent, 14));
            openSettings.setOnClickListener(v -> {
                dialog.dismiss();
                try {
                    Intent details = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:" + getPackageName()));
                    startActivity(details);
                } catch (Exception ignored) {
                    Toast.makeText(this, "请前往系统设置找到「声屿音乐」进行配置", Toast.LENGTH_LONG).show();
                }
            });
            actions.addView(openSettings, new LinearLayout.LayoutParams(0, dp(46), 1.35f));
            content.addView(actions, matchWrap());
        });
    }

    private void showUpdateSheet(UpdateChecker.Release release) {
        showSheet("发现新版本 v" + release.versionName(), (dialog, content) -> {
            content.addView(label("当前版本 v" + installedVersionName(), 13, muted, false));
            gap(content, 12);
            String notes = release.notes().isEmpty() ? "包含播放稳定性优化与体验改进，建议更新。" : release.notes();
            TextView noteView = label(notes, 14, ink, false);
            noteView.setLineSpacing(dp(4), 1f);
            noteView.setPadding(dp(14), dp(12), dp(14), dp(12));
            noteView.setBackground(shape(panelMuted, 14));
            content.addView(noteView, matchWrap());
            gap(content, 14);

            LinearLayout progressWrap = column();
            progressWrap.setVisibility(View.GONE);
            TextView progressText = single("正在准备下载…", 12.5f, muted, false);
            progressWrap.addView(progressText, matchWrap());
            gap(progressWrap, 6);
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgressTintList(ColorStateList.valueOf(accent));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(panelMuted));
            progressWrap.addView(bar, sized(-1, 6));
            content.addView(progressWrap, matchWrap());
            gap(content, 14);

            final java.io.File[] downloadedApk = {null};
            final java.util.concurrent.Future<?>[] downloadTask = {null};

            LinearLayout actions = row();
            TextView later = label("暂不更新", 14, muted, true);
            later.setGravity(Gravity.CENTER);
            later.setBackground(outline(surface, 14, line));
            later.setOnClickListener(v -> {
                if (downloadTask[0] != null) downloadTask[0].cancel(true);
                getPreferences(MODE_PRIVATE).edit().putString(SKIPPED_UPDATE_KEY, release.versionName()).apply();
                dialog.dismiss();
            });
            LinearLayout.LayoutParams laterLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
            laterLp.rightMargin = dp(10);
            actions.addView(later, laterLp);

            TextView download = label("立即下载更新", 14, onAccent, true);
            download.setGravity(Gravity.CENTER);
            download.setBackground(shape(accent, 14));
            download.setOnClickListener(v -> {
                if (downloadedApk[0] != null && downloadedApk[0].isFile()) {
                    launchApkInstaller(downloadedApk[0]);
                    return;
                }
                if (release.candidateDownloadUrls().isEmpty()) {
                    dialog.dismiss();
                    openExternalUrl(release.bestUrl());
                    return;
                }
                download.setEnabled(false);
                download.setAlpha(0.65f);
                download.setText("正在测速…");
                progressWrap.setVisibility(View.VISIBLE);
                bar.setIndeterminate(true);
                progressText.setText("正在多源测速选择最快线路…");
                downloadTask[0] = tasks.submit(() -> {
                    try {
                        java.io.File file = UpdateChecker.downloadApk(this, release, (got, total, stage) ->
                                runOnUiThread(() -> {
                                    if (!dialog.isShowing() || isDestroyed()) return;
                                    if (total > 0 && got > 0) {
                                        int pct = (int) Math.min(100L, got * 100L / total);
                                        bar.setIndeterminate(false);
                                        bar.setProgress(pct);
                                        download.setText(pct >= 100 ? "正在校验…" : ("下载中 " + pct + "%"));
                                        progressText.setText(String.format(Locale.ROOT,
                                                "%s %d%% · %s / %s", stage, pct,
                                                AudioDiskCache.formatBytes(got), AudioDiskCache.formatBytes(total)));
                                    } else {
                                        bar.setIndeterminate(true);
                                        progressText.setText(stage);
                                    }
                                }));
                        runOnUiThread(() -> {
                            if (isDestroyed() || isFinishing()) return;
                            downloadedApk[0] = file;
                            bar.setIndeterminate(false);
                            bar.setProgress(100);
                            progressText.setText("下载完成，点击立即安装");
                            download.setEnabled(true);
                            download.setAlpha(1f);
                            download.setText("立即安装");
                            launchApkInstaller(file);
                        });
                    } catch (Exception err) {
                        runOnUiThread(() -> {
                            if (!dialog.isShowing() || isDestroyed()) return;
                            bar.setIndeterminate(false);
                            bar.setProgress(0);
                            String msg = err.getMessage();
                            progressText.setText("下载失败：" + (msg == null || msg.isEmpty() ? "请检查网络或改用浏览器下载" : msg));
                            download.setEnabled(true);
                            download.setAlpha(1f);
                            download.setText("重试下载");
                        });
                    }
                });
            });
            actions.addView(download, new LinearLayout.LayoutParams(0, dp(46), 1.35f));
            content.addView(actions, matchWrap());

            gap(content, 10);
            TextView browserFallback = single("改用系统浏览器下载", 12.5f, muted, false);
            browserFallback.setGravity(Gravity.CENTER);
            browserFallback.setPadding(dp(8), dp(6), dp(8), dp(4));
            browserFallback.setOnClickListener(v -> {
                if (downloadTask[0] != null) downloadTask[0].cancel(true);
                dialog.dismiss();
                openExternalUrl(release.bestUrl());
            });
            content.addView(browserFallback, matchWrap());
        });
    }

    private void launchApkInstaller(java.io.File apkFile) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this, "请允许「声屿音乐」安装未知应用后返回点击「立即安装」", Toast.LENGTH_LONG).show();
            try {
                Intent perm = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:" + getPackageName()));
                startActivity(perm);
            } catch (Exception ignored) {}
            return;
        }
        try {
            startActivity(UpdateChecker.installIntent(this, apkFile));
        } catch (Exception e) {
            Toast.makeText(this, "无法拉起系统安装器，请改用浏览器下载", Toast.LENGTH_LONG).show();
        }
    }

    private void openExternalUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Exception ignored) {
            Toast.makeText(this, "无法打开浏览器，请访问 GitHub 下载最新版", Toast.LENGTH_LONG).show();
        }
    }

    private String installedVersion() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            long code = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            return getString(R.string.installed_version, info.versionName, code);
        } catch (PackageManager.NameNotFoundException unavailable) {
            return "无法读取";
        }
    }

    private void loadSonosAddress() {
        var preferences = getPreferences(MODE_PRIVATE);
        savedDlnaList.clear();
        String rawList = preferences.getString(SAVED_DLNA_KEY, "");
        if (!rawList.isEmpty()) {
            try {
                org.json.JSONArray arr = new org.json.JSONArray(rawList);
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String loc = o.optString("location");
                    if (loc.isEmpty()) continue;
                    try {
                        savedDlnaList.add(new SavedDlna(
                                o.optString("id"),
                                o.optString("name", "DLNA 设备"),
                                o.optString("model", ""),
                                URI.create(loc)));
                    } catch (IllegalArgumentException ignored) {}
                }
            } catch (org.json.JSONException ignored) {}
        }
        String address = preferences.getString(SONOS_ADDRESS_KEY, "");
        sonosId = preferences.getString(SONOS_ID_KEY, "");
        if (!address.isEmpty() && !sonosId.isEmpty()) {
            try {
                sonosAddress = Renderer.sonosAddress(address);
                if (savedDlnaList.isEmpty()) {
                    savedDlnaList.add(new SavedDlna(sonosId, "Sonos 音响", "Sonos", sonosAddress));
                    persistDlnaList();
                }
            } catch (IllegalArgumentException ignored) {}
        }
    }

    private void persistDlnaList() {
        org.json.JSONArray arr = new org.json.JSONArray();
        try {
            for (SavedDlna d : savedDlnaList) {
                arr.put(new org.json.JSONObject()
                        .put("id", d.id())
                        .put("name", d.name())
                        .put("model", d.model())
                        .put("location", d.location().toString()));
            }
        } catch (org.json.JSONException ignored) {}
        var editor = getPreferences(MODE_PRIVATE).edit();
        editor.putString(SAVED_DLNA_KEY, arr.toString());
        if (savedDlnaList.isEmpty()) {
            sonosAddress = null;
            sonosId = "";
            savedSonos = null;
            editor.remove(SONOS_ADDRESS_KEY).remove(SONOS_ID_KEY);
        } else {
            SavedDlna first = savedDlnaList.get(0);
            sonosAddress = first.location();
            sonosId = first.id();
            editor.putString(SONOS_ADDRESS_KEY, sonosAddress.toString()).putString(SONOS_ID_KEY, sonosId);
        }
        editor.apply();
    }

    private static String savedDlnaKey(SavedDlna d) {
        return !d.id().isEmpty() ? d.id() : d.location().toString();
    }

    private boolean isDlnaSaved(Renderer.Device device) {
        for (SavedDlna s : savedDlnaList) {
            if ((!s.id().isEmpty() && s.id().equals(device.id())) || s.location().equals(device.location())) {
                return true;
            }
        }
        return false;
    }

    private void toggleSaveDlnaDevice(Renderer.Device device) {
        for (int i = 0; i < savedDlnaList.size(); i++) {
            SavedDlna s = savedDlnaList.get(i);
            if ((!s.id().isEmpty() && s.id().equals(device.id())) || s.location().equals(device.location())) {
                savedDlnaList.remove(i);
                resolvedDlna.remove(savedDlnaKey(s));
                persistDlnaList();
                Toast.makeText(this, "已移除「" + device.name() + "」", Toast.LENGTH_SHORT).show();
                renderSonosSetup();
                if (page == Page.APPEARANCE) render();
                return;
            }
        }
        SavedDlna entry = new SavedDlna(device.id(), device.name(), device.model(), device.location());
        savedDlnaList.add(entry);
        resolvedDlna.put(savedDlnaKey(entry), device);
        persistDlnaList();
        Toast.makeText(this, "已保存 DLNA 设备「" + device.name() + "」", Toast.LENGTH_SHORT).show();
        renderSonosSetup();
        if (page == Page.APPEARANCE) render();
    }

    private void showSonosSetup() {
        showSheet("DLNA 音乐投放", (dialog, content) -> sonosRows = content);
        if (scanning) renderSonosSetup();
        else scanOutputs();
    }

    private void renderSonosSetup() {
        LinearLayout content = sonosRows;
        Dialog dialog = sheet;
        if (content == null || dialog == null) return;
        content.removeAllViews();

        if (!savedDlnaList.isEmpty()) {
            content.addView(label("已保存设备（" + savedDlnaList.size() + " 台，点击可移除）", 12, muted, true), matchWrap());
            gap(content, 8);
            for (int i = 0; i < savedDlnaList.size(); i++) {
                SavedDlna saved = savedDlnaList.get(i);
                String host = saved.location().getHost() + (saved.location().getPort() > 0 ? ":" + saved.location().getPort() : "");
                String sub = (saved.model().isEmpty() ? "DLNA 设备" : saved.model()) + " · " + host;
                LinearLayout card = sheetRow("cast", saved.name(), sub, false, () -> {
                    savedDlnaList.remove(saved);
                    resolvedDlna.remove(savedDlnaKey(saved));
                    persistDlnaList();
                    Toast.makeText(this, "已移除「" + saved.name() + "」", Toast.LENGTH_SHORT).show();
                    renderSonosSetup();
                    if (page == Page.APPEARANCE) render();
                });
                card.setBackground(outline(surface, 14, line));
                card.addView(new Glyph("check", accent), sized(28, 28));
                content.addView(card, matchWrap());
                if (i + 1 < savedDlnaList.size()) gap(content, 8);
            }
            gap(content, 14);
        }

        if (scanning) {
            content.addView(label("局域网发现的 DLNA 设备", 12, muted, true), matchWrap());
            gap(content, 6);
            TextView status = label("正在查找同一 Wi-Fi 下的 DLNA 设备…", 14, muted, false);
            status.setGravity(Gravity.CENTER_VERTICAL);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            content.addView(status, sized(-1, 48));
            return;
        }

        List<Renderer.Device> unsaved = new ArrayList<>();
        for (Renderer.Device device : outputs) {
            if (!isDlnaSaved(device)) unsaved.add(device);
        }
        if (!unsaved.isEmpty()) {
            content.addView(label("局域网发现的新设备（点击保存）", 12, muted, true), matchWrap());
            gap(content, 8);
            for (int i = 0; i < unsaved.size(); i++) {
                Renderer.Device device = unsaved.get(i);
                String host = device.location().getHost();
                String detail = "点击保存 · " + (device.model().isEmpty() ? host : device.model());
                LinearLayout card = sheetRow("cast", device.name(), detail, false,
                        () -> toggleSaveDlnaDevice(device));
                card.setBackground(outline(panelMuted, 14, line));
                content.addView(card, matchWrap());
                if (i + 1 < unsaved.size()) gap(content, 8);
            }
            gap(content, 10);
        } else if (outputs.isEmpty() && savedDlnaList.isEmpty()) {
            content.addView(label("未发现 DLNA 设备，请确认手机与设备在同一 Wi-Fi。", 14, muted, false), matchWrap());
            gap(content, 8);
        }
        gap(content, 6);
        content.addView(sheetRow("edit", "手动添加设备 IP", "支持局域网内的 DLNA 音响或电视",
                false, this::editSonos), matchWrap());
        content.addView(sheetRow("search", "重新查找", "", false, this::scanOutputs), matchWrap());
        if (!savedDlnaList.isEmpty()) {
            content.addView(sheetRow("trash", "清空全部已保存设备", "", false, () -> {
                savedDlnaList.clear();
                resolvedDlna.clear();
                persistDlnaList();
                Toast.makeText(this, "已清空保存的 DLNA 设备", Toast.LENGTH_SHORT).show();
                renderSonosSetup();
                if (page == Page.APPEARANCE) render();
            }), matchWrap());
        }
    }

    private void editSonos() {
        showSheet("手动添加 DLNA 设备", (dialog, content) -> {
            content.addView(label("输入局域网 IP、IP:端口 或完整描述地址。", 14, muted, false));
            gap(content, 10);
            EditText address = new EditText(this);
            address.setHint("例如 192.168.1.20 或 192.168.1.30:49152/description.xml");
            address.setSingleLine(true);
            address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            address.setImeOptions(EditorInfo.IME_ACTION_DONE);
            address.setTextColor(ink);
            address.setHintTextColor(muted);
            address.setPadding(dp(12), 0, dp(12), 0);
            address.setBackground(outline(panelMuted, 12, line));
            content.addView(address, sized(-1, 52));
            gap(content, 10);
            TextView status = label("", 14, muted, false);
            status.setVisibility(View.GONE);
            content.addView(status, matchWrap());
            gap(content, 10);
            Runnable save = () -> checkAndSaveSonos(dialog, address, status);
            address.setOnEditorActionListener((view, action, event) -> {
                if (action != EditorInfo.IME_ACTION_DONE) return false;
                save.run();
                return true;
            });
            sheetButtons(content, dialog, "验证并保存", save);
        });
    }

    private void checkAndSaveSonos(Dialog dialog, EditText input, TextView status) {
        if (!input.isEnabled()) return;
        URI address;
        try {
            address = Renderer.sonosAddress(input.getText().toString());
        } catch (IllegalArgumentException invalid) {
            input.setError("请输入有效的局域网 IPv4 地址，可带端口");
            return;
        }
        input.setEnabled(false);
        status.setText("正在连接 DLNA 设备…");
        status.setVisibility(View.VISIBLE);
        tasks.execute(() -> {
            Renderer.Device device = lookupDlna(address);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || !dialog.isShowing()) return;
                input.setEnabled(true);
                if (device == null) {
                    status.setText("无法连接该 DLNA 设备，请检查地址与 Wi-Fi。");
                    return;
                }
                if (!isDlnaSaved(device)) {
                    SavedDlna entry = new SavedDlna(device.id(), device.name(), device.model(), device.location());
                    savedDlnaList.add(entry);
                    resolvedDlna.put(savedDlnaKey(entry), device);
                    persistDlnaList();
                }
                dialog.dismiss();
                if (page == Page.APPEARANCE) render();
                Toast.makeText(this, "已保存 DLNA 设备「" + device.name() + "」", Toast.LENGTH_SHORT).show();
            });
        });
    }

    private Renderer.Device lookupDlna(URI address) {
        try { return Renderer.connectDlna(address); }
        catch (Exception unavailable) { return null; }
    }

    private void showSourceManager() {
        List<LxSources.Source> installed = lxSources.all();
        String title = installed.isEmpty() ? "洛雪自定义音源" : "洛雪自定义音源（已导入 " + installed.size() + " 个）";
        showSheet(title, (dialog, content) -> {
            if (installed.isEmpty()) {
                content.addView(label("平台歌曲无法播放时，会自动尝试已添加的洛雪音源。", 14, muted, false), matchWrap());
            } else {
                for (int i = 0; i < installed.size(); i++) {
                    LxSources.Source source = installed.get(i);
                    PlaybackFallback.Health health = playback == null
                            ? new PlaybackFallback.Health(0, 0, false) : playback.sourceHealth(source);
                    String state = health.abnormal() ? "异常" : "正常";
                    String summary = state + " · 成功 " + health.successes() + " · 失败 " + health.failures();
                    boolean canMoveUp = i > 0;
                    boolean canMoveDown = i + 1 < installed.size();
                    content.addView(sheetRow("code", source.name(), summary, false,
                            () -> showSheet(source.name(), (details, actions) -> {
                                String hostLabel = LxSources.isLocal(source) ? "本地导入脚本" : URI.create(source.url()).getHost();
                                actions.addView(label(hostLabel, 13, muted, false), matchWrap());
                                actions.addView(sheetRow("pulse", "测速与诊断", "验证初始化与实际取流耗时", false, () -> {
                                    details.dismiss();
                                    diagnoseLxSource(source);
                                }), matchWrap());
                                if (!LxSources.isLocal(source)) {
                                    actions.addView(sheetRow("refresh", "更新远程脚本", "重新下载并验证最新版本", false, () -> {
                                        details.dismiss();
                                        updateLxSource(source);
                                    }), matchWrap());
                                }
                                if (canMoveUp) actions.addView(sheetRow("chevron-up", "上移", "", false,
                                        () -> moveLxSource(source, -1)), matchWrap());
                                if (canMoveDown) actions.addView(sheetRow("chevron-down", "下移", "", false,
                                        () -> moveLxSource(source, 1)), matchWrap());
                                actions.addView(sheetRow("trash", "移除音源", "", false, () -> {
                                    lxSources.remove(source);
                                    if (page == Page.APPEARANCE) render();
                                    else if (tab == Tab.DISCOVER) refreshBrowse();
                                    showSourceManager();
                                }), matchWrap());
                            })), matchWrap());
                }
            }
            gap(content, 12);
            LinearLayout btnRow = row();
            TextView add = pill("添加洛雪音源", this::addLxSource);
            add.setTextColor(onAccent);
            add.setBackground(ripple(accent, 12));
            btnRow.addView(add, new LinearLayout.LayoutParams(0, dp(46), 1));
            btnRow.addView(new View(this), sized(10, 1));
            TextView local = pill("本地 .js 导入", this::pickLocalLxScript);
            local.setTextColor(accent);
            local.setBackground(ripple(soft, 12));
            btnRow.addView(local, new LinearLayout.LayoutParams(0, dp(46), 1));
            content.addView(btnRow, matchWrap());
        });
    }

    private void pickLocalLxScript() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQ_PICK_LX_JS);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_LX_JS && resultCode == RESULT_OK && data != null && data.getData() != null) {
            android.net.Uri uri = data.getData();
            Toast.makeText(this, "正在导入并验证本地脚本…", Toast.LENGTH_SHORT).show();
            tasks.execute(() -> {
                try {
                    String fileName = queryDisplayName(uri);
                    String baseName = fileName.replaceFirst("(?i)\\.js$", "").trim();
                    if (baseName.isEmpty()) baseName = "本地洛雪源";
                    String script;
                    try (var in = getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new java.io.IOException("无法读取所选文件");
                        script = Catalog.read(in, 1024 * 1024);
                    }
                    LxSources.Source installed = lxSources.installLocal(baseName, script);
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        Toast.makeText(this, "已导入本地音源「" + installed.name() + "」", Toast.LENGTH_SHORT).show();
                        if (page == Page.APPEARANCE) render();
                        else if (tab == Tab.DISCOVER) refreshBrowse();
                        showSourceManager();
                    });
                } catch (Throwable err) {
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        String msg = err.getMessage();
                        Toast.makeText(this, msg == null || msg.isEmpty() ? "本地脚本导入失败" : msg, Toast.LENGTH_LONG).show();
                    });
                }
            });
        } else if (requestCode == REQ_EXPORT_BACKUP && resultCode == RESULT_OK && data != null && data.getData() != null) {
            android.net.Uri uri = data.getData();
            List<Catalog.Song> favCopy = new ArrayList<>(favorites);
            tasks.execute(() -> {
                try {
                    String json = BackupManager.exportJson(this, favCopy, library, savedRemotePlaylists, tasteProfile);
                    try (var out = getContentResolver().openOutputStream(uri, "wt")) {
                        if (out == null) throw new java.io.IOException("无法写入目标文件");
                        out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        out.flush();
                    }
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        Toast.makeText(this, "备份已成功导出（不含敏感凭证）", Toast.LENGTH_LONG).show();
                    });
                } catch (Throwable err) {
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        String msg = err.getMessage();
                        Toast.makeText(this, msg == null || msg.isEmpty() ? "导出备份失败" : "导出失败：" + msg, Toast.LENGTH_LONG).show();
                    });
                }
            });
        } else if (requestCode == REQ_IMPORT_BACKUP && resultCode == RESULT_OK && data != null && data.getData() != null) {
            android.net.Uri uri = data.getData();
            Toast.makeText(this, "正在读取并恢复备份…", Toast.LENGTH_SHORT).show();
            tasks.execute(() -> {
                try {
                    String raw;
                    try (var in = getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new java.io.IOException("无法读取备份文件");
                        raw = Catalog.read(in, 8 * 1024 * 1024);
                    }
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        try {
                            BackupManager.RestoreResult res = BackupManager.importJson(
                                    this, raw, favorites, library, savedRemotePlaylists, tasteProfile);
                            if (res.favoritesAdded() > 0) saveFavorites();
                            if (page == Page.APPEARANCE || page == Page.FAVORITES || tab == Tab.MINE) render();
                            String summary = "恢复完成：新增收藏 " + res.favoritesAdded()
                                    + " 首，歌单 " + res.playlistsAdded()
                                    + " 个（" + res.playlistSongsAdded() + " 首），收藏歌单 "
                                    + res.remotePlaylistsAdded() + " 个";
                            Toast.makeText(this, summary, Toast.LENGTH_LONG).show();
                        } catch (Throwable parseErr) {
                            String msg = parseErr.getMessage();
                            Toast.makeText(this, msg == null || msg.isEmpty() ? "备份文件格式无效" : msg, Toast.LENGTH_LONG).show();
                        }
                    });
                } catch (Throwable err) {
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        String msg = err.getMessage();
                        Toast.makeText(this, msg == null || msg.isEmpty() ? "读取备份失败" : msg, Toast.LENGTH_LONG).show();
                    });
                }
            });
        }
    }

    private void showBackupSheet() {
        showSheet("数据备份与恢复", (dialog, content) -> {
            content.addView(label("导出或恢复本地 JSON 备份，覆盖我喜欢的音乐、自建歌单、收藏的远程歌单、平台优先级与音质偏好，不包含任何账号密码或敏感凭证。", 13, muted, false), matchWrap());
            gap(content, 12);
            content.addView(sheetRow("backup", "导出备份文件 (.json)", "通过系统文件选择器保存到本机或网盘目录", false, () -> {
                dialog.dismiss();
                launchBackupExport();
            }), matchWrap());
            content.addView(sheetRow("restore", "从备份文件恢复", "合并导入收藏与歌单，不覆盖现有曲目", false, () -> {
                dialog.dismiss();
                launchBackupImport();
            }), matchWrap());
        });
    }

    private void launchBackupExport() {
        try {
            String date = new java.text.SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new java.util.Date());
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, "shengyu-backup-" + date + ".json");
            startActivityForResult(intent, REQ_EXPORT_BACKUP);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private void launchBackupImport() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain"});
            startActivityForResult(intent, REQ_IMPORT_BACKUP);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private String queryDisplayName(android.net.Uri uri) {
        try (var cursor = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String n = cursor.getString(0);
                if (n != null && !n.trim().isEmpty()) return n.trim();
            }
        } catch (Exception ignored) {}
        String last = uri.getLastPathSegment();
        return last == null ? "本地音源.js" : last;
    }

    private void updateLxSource(LxSources.Source source) {
        Toast.makeText(this, "正在更新「" + source.name() + "」…", Toast.LENGTH_SHORT).show();
        tasks.execute(() -> {
            try {
                lxSources.updateRemote(source);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    Toast.makeText(this, "「" + source.name() + "」已更新到最新脚本", Toast.LENGTH_SHORT).show();
                    showSourceManager();
                });
            } catch (Throwable err) {
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    String msg = err.getMessage();
                    Toast.makeText(this, "更新失败：" + (msg == null || msg.isEmpty() ? err.getClass().getSimpleName() : msg), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void diagnoseLxSource(LxSources.Source source) {
        showSheet("诊断：" + source.name(), (dialog, content) -> {
            TextView reportView = label("正在初始化并测试取流，请稍候…", 14, muted, false);
            content.addView(reportView, matchWrap());
            tasks.execute(() -> {
                String report = lxSources.diagnose(source);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    reportView.setText(report);
                    reportView.setTextColor(ink);
                });
            });
        });
    }

    private void showQualitySettingsSheet() {
        showSheet("音质与流量策略", (dialog, content) -> {
            content.addView(label("Wi-Fi 下默认音质", 13, muted, true), matchWrap());
            gap(content, 6);
            QualityPreferences.Level curWifi = QualityPreferences.wifiLevel(this);
            for (QualityPreferences.Level level : QualityPreferences.Level.values()) {
                content.addView(sheetRow("wave", level.label, "", level == curWifi, () -> {
                    QualityPreferences.setWifiLevel(this, level);
                    dialog.dismiss();
                    if (page == Page.APPEARANCE) render();
                }), matchWrap());
            }
            gap(content, 12);
            content.addView(label("移动网络下默认音质", 13, muted, true), matchWrap());
            gap(content, 6);
            QualityPreferences.Level curCell = QualityPreferences.cellularLevel(this);
            for (QualityPreferences.Level level : QualityPreferences.Level.values()) {
                content.addView(sheetRow("wave", level.label, "", level == curCell, () -> {
                    QualityPreferences.setCellularLevel(this, level);
                    dialog.dismiss();
                    if (page == Page.APPEARANCE) render();
                }), matchWrap());
            }
        });
    }

    private void showCacheSettingsSheet() {
        showSheet("边听边存缓存", (dialog, content) -> {
            long used = AudioDiskCache.usedBytes(this);
            int current = AudioDiskCache.limitMb(this);
            content.addView(label("当前已缓存：" + AudioDiskCache.formatBytes(used)
                    + "（重播已缓存歌曲免流量秒开）", 13, muted, false), matchWrap());
            gap(content, 10);
            for (int mb : AudioDiskCache.LIMIT_OPTIONS_MB) {
                content.addView(sheetRow("storage", AudioDiskCache.limitLabel(mb), "", mb == current, () -> {
                    AudioDiskCache.setLimitMb(this, mb);
                    dialog.dismiss();
                    if (page == Page.APPEARANCE) render();
                }), matchWrap());
            }
            gap(content, 12);
            TextView clearBtn = pill("一键清理音频缓存", () -> {
                AudioDiskCache.clear(this);
                Toast.makeText(this, "已清理音频缓存", Toast.LENGTH_SHORT).show();
                dialog.dismiss();
                if (page == Page.APPEARANCE) render();
            });
            clearBtn.setTextColor(dangerColor);
            clearBtn.setBackground(ripple(soft, 12));
            content.addView(clearBtn, sized(-1, 46));
        });
    }

    private void moveLxSource(LxSources.Source source, int direction) {
        lxSources.move(source, direction);
        if (tab == Tab.DISCOVER) refreshBrowse();
        showSourceManager();
    }

    private void addLxSource() {
        showSheet("添加洛雪音源", (dialog, content) -> {
            content.addView(label("脚本地址", 14, ink, true), matchWrap());
            gap(content, 6);
            LinearLayout linkField = row();
            EditText address = sourceField("https://…/latest.js", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            address.setImeOptions(EditorInfo.IME_ACTION_NEXT);
            address.setContentDescription("脚本地址");
            linkField.addView(address, new LinearLayout.LayoutParams(0, dp(48), 1));
            TextView paste = pill("粘贴", () -> pasteSourceAddress(address));
            paste.setTextColor(accent);
            paste.setBackground(ripple(soft, 12));
            LinearLayout.LayoutParams pasteBounds = sized(58, 48);
            pasteBounds.leftMargin = dp(8);
            linkField.addView(paste, pasteBounds);
            content.addView(linkField, matchWrap());
            gap(content, 14);

            content.addView(label("音源名称", 14, ink, true), matchWrap());
            gap(content, 6);
            EditText name = sourceField("显示在发现页的平台栏", InputType.TYPE_CLASS_TEXT);
            name.setContentDescription("音源名称");
            name.setImeOptions(EditorInfo.IME_ACTION_DONE);
            content.addView(name, sized(-1, 48));

            LinearLayout feedback = row();
            ProgressBar progress = new ProgressBar(this);
            progress.setIndeterminateTintList(ColorStateList.valueOf(accent));
            feedback.addView(progress, sized(20, 20));
            TextView status = label("", 13, muted, false);
            status.setPadding(dp(8), dp(7), dp(4), dp(7));
            feedback.addView(status, weight());
            feedback.setVisibility(View.GONE);
            content.addView(feedback, matchWrap());
            gap(content, 16);

            TextView submit = label("验证并添加", 14, onAccent, true);
            submit.setGravity(Gravity.CENTER);
            submit.setTextColor(onAccent);
            submit.setBackground(ripple(accent, 12));
            content.addView(submit, sized(-1, 48));
            submit.setOnClickListener(view -> {
                String url;
                try { url = LxSources.importAddress(address.getText().toString()).toString(); }
                catch (IllegalArgumentException invalid) {
                    address.requestFocus();
                    address.setError("请输入有效的 HTTP 或 HTTPS 脚本地址");
                    return;
                }
                String title = name.getText().toString().trim();
                if (title.isEmpty() || title.length() > 24) {
                    name.requestFocus();
                    name.setError("请输入 1 到 24 个字符");
                    return;
                }
                getSystemService(InputMethodManager.class).hideSoftInputFromWindow(name.getWindowToken(), 0);
                for (View widget : new View[] {address, name, paste, submit}) widget.setEnabled(false);
                submit.setAlpha(.55f);
                submit.setText("正在验证…");
                status.setText(R.string.lx_validating);
                progress.setVisibility(View.VISIBLE);
                feedback.setVisibility(View.VISIBLE);
                sourceImportDialog = dialog;
                sourceImportTask = tasks.submit(() -> {
                    LxSources.Source added = null;
                    String failure = "";
                    try { added = lxSources.install(title, url); }
                    catch (java.io.IOException error) {
                        failure = error.getMessage();
                    } catch (Throwable error) {
                        failure = "脚本运行失败：" + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
                    }
                    LxSources.Source installed = added;
                    String message = failure == null ? "无法读取洛雪脚本" : failure;
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing() || !dialog.isShowing() || sourceImportDialog != dialog) return;
                        sourceImportTask = null;
                        if (installed != null) {
                            dialog.dismiss();
                            int total = lxSources.all().size();
                            Toast.makeText(this, "已添加 " + installed.name() + "（当前共导入 " + total + " 个音源）", Toast.LENGTH_SHORT).show();
                            if (page == Page.APPEARANCE) render();
                            else if (tab == Tab.DISCOVER) refreshBrowse();
                            showSourceManager();
                            return;
                        }
                        for (View widget : new View[] {address, name, paste, submit}) widget.setEnabled(true);
                        progress.setVisibility(View.GONE);
                        submit.setAlpha(1f);
                        submit.setText("重新验证");
                        status.setText(message);
                    });
                });
            });
            address.setOnEditorActionListener((view, action, event) -> {
                if (action != EditorInfo.IME_ACTION_NEXT) return false;
                name.requestFocus();
                return true;
            });
            name.setOnEditorActionListener((view, action, event) -> {
                if (action != EditorInfo.IME_ACTION_DONE) return false;
                if (submit.isEnabled()) submit.performClick();
                return true;
            });
        });
    }

    private void pasteSourceAddress(EditText address) {
        var clip = getSystemService(ClipboardManager.class).getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) {
            address.setError("剪贴板里没有脚本地址");
            return;
        }
        CharSequence content = clip.getItemAt(0).getText();
        try {
            String url = LxSources.importAddress(content == null ? "" : content.toString()).toString();
            address.setText(url);
            address.setError(null);
            address.setSelection(url.length());
        } catch (IllegalArgumentException invalid) {
            address.setError("剪贴板里没有有效的脚本地址");
        }
    }

    private void pastePlaylistLink(EditText input) {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        var clip = cm == null ? null : cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) {
            input.setError("剪贴板为空");
            return;
        }
        CharSequence content = clip.getItemAt(0).coerceToText(this);
        String text = content == null ? "" : content.toString().trim();
        if (text.isEmpty()) {
            input.setError("剪贴板为空");
            return;
        }
        input.setText(text);
        input.setError(null);
        input.setSelection(text.length());
    }
    private EditText sourceField(String hint, int type) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(type);
        input.setTextColor(ink);
        input.setHintTextColor(muted);
        input.setHint(hint);
        input.setPadding(dp(12), 0, dp(12), 0);
        input.setBackground(outline(panelMuted, 12, line));
        return input;
    }

    private TextView platformChip(String name, boolean selected, Runnable action) {
        TextView chip = pill(name, action);
        chip.setTextSize(13);
        chip.setTextColor(selected ? onAccent : muted);
        chip.setBackground(ripple(selected ? accent : surface, 10));
        chip.setPadding(dp(11), 0, dp(11), 0);
        chip.setSelected(selected);
        return chip;
    }

    private void renderDiscovery() {
        setPrimaryHeader("发现");
        // Local "Continue Listening" 2x2 shortcut grid for returning listeners
        renderContinueListening();
        // Compact dual-card row: "为你推荐" (Daily Mix 25) + "私人漫游" (Infinite Radio)
        renderRecommendationBanner();
        // Unified multi-platform curated shelves — no platform switcher tabs
        renderDiscoveryHero();
        renderRecommendations(true);
        if (activeChart != null) renderChart(true);
        renderChartDirectory(true);
    }

    private void renderRecommendationBanner() {
        if (tasteProfile != null && dailyMix.isEmpty() && !dailyLoading) {
            loadDailyMix(false);
        }
        LinearLayout banner = row();

        // Left 62%: Daily Mix card with 2x2 cover mosaic
        FrameLayout dailyCard = new FrameLayout(this);
        dailyCard.setBackground(outline(surface, 16, line));
        dailyCard.setPadding(dp(11), dp(11), dp(11), dp(11));
        LinearLayout dailyInner = row();
        dailyInner.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout mosaic = new FrameLayout(this);
        mosaic.setBackground(shape(soft, 12));
        mosaic.setClipToOutline(true);
        mosaic.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(12));
            }
        });
        if (!dailyMix.isEmpty()) {
            List<Catalog.Song> previewSongs = new ArrayList<>();
            for (int i = 0; i < Math.min(4, dailyMix.size()); i++) previewSongs.add(dailyMix.get(i).song());
            PlaylistLibrary.Playlist tmp = new PlaylistLibrary.Playlist("daily_mix", "为你推荐", previewSongs);
            FrameLayout cov = playlistCover(tmp, 12);
            mosaic.addView(cov, new FrameLayout.LayoutParams(-1, -1));
        } else {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xffd94338, 0xff5a2248});
            mosaic.setBackground(g);
            Glyph note = new Glyph("note", 0xE6FFFFFF);
            note.setGlyphSize(26);
            mosaic.addView(note, new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
        }
        dailyInner.addView(mosaic, sized(74, 74));

        LinearLayout dailyMeta = column();
        dailyMeta.setPadding(dp(10), 0, dp(2), 0);
        dailyMeta.addView(single("为你推荐", 15.5f, ink, true), matchWrap());
        gap(dailyMeta, 3);
        String sub = dailyLoading && dailyMix.isEmpty()
                ? "正在分析你的听歌口味…"
                : (!dailySubtitle.isEmpty() ? dailySubtitle : "基于本地口味 · 每日精选");
        TextView subView = label(sub, 11.5f, muted, false);
        subView.setMaxLines(2);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        dailyMeta.addView(subView, matchWrap());
        gap(dailyMeta, 6);
        TextView playPill = single("▶ 立即播放", 11, onAccent, true);
        playPill.setPadding(dp(10), dp(4), dp(10), dp(4));
        playPill.setBackground(shape(accent, 99));
        playPill.setOnClickListener(v -> {
            if (!dailyMix.isEmpty()) {
                List<Catalog.Song> list = new ArrayList<>();
                for (RecommendationEngine.RecommendedSong r : dailyMix) list.add(r.song());
                activeOriginKey = "daily_mix";
                play(list, 0, PlaybackOrder.Mode.SEQUENTIAL);
            } else {
                enter(Page.DAILY_MIX);
            }
        });
        dailyMeta.addView(playPill, sized(-2, -2));
        dailyInner.addView(dailyMeta, weight());
        dailyCard.addView(dailyInner, new FrameLayout.LayoutParams(-1, -1));
        PlayingEqView dailyEq = new PlayingEqView(this, accent);
        dailyEq.setVisibility(View.GONE);
        dailyCard.addView(dailyEq, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.END | Gravity.TOP));
        dailyCard.setOnClickListener(v -> enter(Page.DAILY_MIX));
        attachCardPress(dailyCard);
        registerOriginCard("daily_mix", dailyCard, null, dailyEq, true, surface, 16);
        banner.addView(dailyCard, new LinearLayout.LayoutParams(0, dp(112), 1.62f));

        banner.addView(new View(this), sized(10, 1));

        // Right 38%: Personal Roaming card
        LinearLayout roamCard = column();
        GradientDrawable roamBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff282438, 0xff5a2234, 0xff161822});
        roamBg.setCornerRadius(dp(16));
        roamCard.setBackground(roamBg);
        roamCard.setPadding(dp(12), dp(12), dp(12), dp(12));
        FrameLayout roamIconSlot = new FrameLayout(this);
        Glyph wave = new Glyph("wave", 0xF5FFFFFF);
        wave.setGlyphSize(20);
        PlayingEqView roamEq = new PlayingEqView(this, 0xFFFFFFFF);
        roamEq.setVisibility(View.GONE);
        roamIconSlot.addView(wave, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        roamIconSlot.addView(roamEq, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        roamCard.addView(roamIconSlot, sized(24, 24));
        roamCard.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));
        boolean roamingNow = playback != null && playback.isRoaming();
        roamCard.addView(single(roamingNow ? "漫游中" : "私人漫游", 15, 0xFFFFFFFF, true), matchWrap());
        gap(roamCard, 2);
        roamCard.addView(single(roamingStarting ? "正在生成…" : "无限顺耳电台", 11, 0xCCFFFFFF, false), matchWrap());
        roamCard.setOnClickListener(v -> startPersonalRoaming(null));
        attachCardPress(roamCard);
        registerOriginCard("roaming", roamCard, wave, roamEq, false, 0, 16);
        banner.addView(roamCard, new LinearLayout.LayoutParams(0, dp(112), 1f));

        body.addView(banner, matchWrap());
        gap(body, 18);
    }

    private void loadDailyMix(boolean forceRefresh) {
        if (tasteProfile == null || dailyLoading) return;
        dailyLoading = true;
        if (page == Page.DAILY_MIX) render();
        PlayHistoryStore hist = playback == null ? null : playback.history();
        if (hist != null) tasteProfile.bootstrapIfNeeded(favorites, library, hist);
        tasks.execute(() -> {
            RecommendationEngine.DailyResult res = RecommendationEngine.generateDailyMix(
                    this, tasteProfile, hist, forceRefresh);
            runOnUiThread(() -> {
                dailyLoading = false;
                if (isDestroyed() || isFinishing()) return;
                dailyMix = new ArrayList<>(res.mainList());
                dailyReserve = new ArrayList<>(res.reservePool());
                dailySubtitle = res.subtitle();
                if (page == Page.DAILY_MIX) {
                    browseDirty = true;
                    render();
                } else if (page == Page.MAIN && tab == Tab.DISCOVER) {
                    renderKeepingScroll();
                } else {
                    browseDirty = true;
                }
            });
        });
    }

    private void startPersonalRoaming(Catalog.Song anchorOrNull) {
        if (roamingStarting || playback == null || tasteProfile == null) return;
        roamingStarting = true;
        Toast.makeText(this, anchorOrNull == null ? "正在开启私人漫游…" : "正在以《" + anchorOrNull.first().title() + "》开启同风格漫游…",
                Toast.LENGTH_SHORT).show();
        if (page == Page.MAIN && tab == Tab.DISCOVER) renderKeepingScroll();
        tasks.execute(() -> {
            java.util.Set<String> exclude = new java.util.HashSet<>();
            if (anchorOrNull != null) exclude.add(TasteProfileStore.songKey(anchorOrNull));
            List<RecommendationEngine.RecommendedSong> batch =
                    RecommendationEngine.fetchRoamingBatch(this, tasteProfile, anchorOrNull, exclude, 15);
            List<Catalog.Song> initial = new ArrayList<>();
            if (anchorOrNull != null) initial.add(anchorOrNull);
            for (RecommendationEngine.RecommendedSong r : batch) initial.add(r.song());
            runOnUiThread(() -> {
                roamingStarting = false;
                if (isDestroyed() || isFinishing()) return;
                if (initial.isEmpty()) {
                    Toast.makeText(this, "暂时无法生成漫游曲目，请稍后重试", Toast.LENGTH_SHORT).show();
                    if (page == Page.MAIN && tab == Tab.DISCOVER) renderKeepingScroll();
                    return;
                }
                keepService();
                activeOriginKey = "roaming";
                playback.startRoaming(initial, anchorOrNull);
                enter(Page.PLAYER);
            });
        });
    }

    private void renderDailyMixPage() {
        Glyph refreshBtn = icon("repeat", "换一批", accent, () -> loadDailyMix(true));
        setSubHeader("为你推荐", refreshBtn);

        if (tasteProfile != null && tasteProfile.isEmpty()) {
            // Cold-start style picker for brand-new users
            LinearLayout card = column();
            card.setBackground(outline(surface, 16, line));
            card.setPadding(dp(14), dp(14), dp(14), dp(14));
            card.addView(label("选 1~3 个喜欢的风格，立即定制专属推荐", 14.5f, ink, true), matchWrap());
            gap(card, 10);
            java.util.Set<String> picked = new java.util.LinkedHashSet<>(tasteProfile.coldStartStyles());
            FlowWrapLayout wrap = new FlowWrapLayout(this, dp(8), dp(8));
            for (String style : TasteProfileStore.COLD_START_STYLES) {
                TextView chip = single(style, 12.5f, picked.contains(style) ? onAccent : ink, picked.contains(style));
                chip.setPadding(dp(13), dp(7), dp(13), dp(7));
                chip.setBackground(picked.contains(style) ? shape(accent, 99) : outline(theme.inputBg, 99, line));
                chip.setOnClickListener(v -> {
                    if (picked.contains(style)) picked.remove(style);
                    else if (picked.size() < 3) picked.add(style);
                    boolean active = picked.contains(style);
                    chip.setTextColor(active ? onAccent : ink);
                    chip.setBackground(active ? shape(accent, 99) : outline(theme.inputBg, 99, line));
                });
                wrap.addView(chip);
            }
            card.addView(wrap, matchWrap());
            gap(card, 12);
            TextView apply = pill("生成我的专属推荐", () -> {
                if (picked.isEmpty()) {
                    Toast.makeText(this, "请至少选择一个风格", Toast.LENGTH_SHORT).show();
                    return;
                }
                tasteProfile.setColdStartStyles(new ArrayList<>(picked));
                loadDailyMix(true);
            });
            apply.setTextColor(onAccent);
            apply.setBackground(ripple(accent, 12));
            card.addView(apply, sized(-1, 44));
            body.addView(card, matchWrap());
            gap(body, 16);
        }

        if (dailyLoading && dailyMix.isEmpty()) {
            showLoading("正在结合你的听歌口味生成今日推荐…");
            return;
        }
        if (dailyMix.isEmpty()) {
            loadDailyMix(false);
            showLoading("正在生成今日推荐…");
            return;
        }

        List<Catalog.Song> allSongs = new ArrayList<>();
        for (RecommendationEngine.RecommendedSong r : dailyMix) allSongs.add(r.song());
        PlaylistLibrary.Playlist tmp = new PlaylistLibrary.Playlist("daily_hero", "为你推荐", allSongs);
        FrameLayout cover = playlistCover(tmp, 16);
        cover.setElevation(dp(10));
        addImmersiveHero(cover, "今日为你推荐", dailySubtitle.isEmpty() ? allSongs.size() + " 首精选" : dailySubtitle);

        List<Catalog.Song> playable = available(allSongs);
        addDualPlayActions(playable, () -> play(playable, 0, PlaybackOrder.Mode.SEQUENTIAL),
                () -> play(playable, new Random().nextInt(playable.size()), PlaybackOrder.Mode.SHUFFLE));
        gap(body, 10);

        for (int i = 0; i < dailyMix.size(); i++) {
            final int idx = i;
            RecommendationEngine.RecommendedSong rec = dailyMix.get(i);
            Catalog.Song song = rec.song();
            Catalog.Track track = song.first();
            LinearLayout line = row();
            line.setMinimumHeight(dp(64));
            line.setPadding(dp(6), dp(7), dp(2), dp(7));

            FrameLayout art = artwork(9);
            setArtwork((ImageView) art.getChildAt(1), CoverArt.Thumbnail.forSong(song));
            line.addView(art, sized(48, 48));

            boolean isCurrent = now != null && now.song() != null && Catalog.sameSong(now.song(), song);
            LinearLayout details = column();
            details.setGravity(Gravity.CENTER_VERTICAL);
            TextView titleView = single(track.title(), 15, isCurrent ? accent : ink, true);
            details.addView(titleView, matchWrap());
            gap(details, 2);
            String artistStr = track.artist().isEmpty() ? SourcePreferences.shortName(track.source()) : track.artist();
            String subLine = rec.reason().isEmpty() ? artistStr : artistStr + " · " + rec.reason();
            details.addView(single(subLine, 12, muted, false), matchWrap());
            LinearLayout.LayoutParams dLp = weight();
            dLp.leftMargin = dp(11);
            line.addView(details, dLp);

            Glyph more = icon("more", "歌曲选项", muted, () -> songOptions(song, null));
            line.addView(more, sized(42, 46));
            line.setBackground(ripple(isCurrent ? soft : paper, 13));
            line.setOnClickListener(v -> play(allSongs, idx, PlaybackOrder.Mode.SEQUENTIAL));
            body.addView(line, matchWrap());
            if (i + 1 < dailyMix.size()) gap(body, 2);
        }
    }

    private void showDislikeSheet(Catalog.Song song) {
        if (song == null || tasteProfile == null) return;
        String artist = TasteProfileStore.primaryArtist(song.first().artist());
        showSheet("减少推荐", (dialog, content) -> {
            content.addView(sheetRow("ban", "不再推荐这首歌", "移出推荐列表并自动补位新歌", false, () -> {
                dialog.dismiss();
                tasteProfile.dislikeSong(song);
                replaceDislikedInDailyMix(song, null);
                Toast.makeText(this, "已减少此类推荐", Toast.LENGTH_SHORT).show();
            }), matchWrap());
            if (!artist.isEmpty()) {
                content.addView(sheetRow("user", "不再推荐该歌手（" + artist + "）", "屏蔽该歌手的后续推荐，可在设置中随时恢复", false, () -> {
                    dialog.dismiss();
                    tasteProfile.dislikeArtist(artist);
                    replaceDislikedInDailyMix(null, artist);
                    Toast.makeText(this, "将不再推荐 " + artist, Toast.LENGTH_SHORT).show();
                }), matchWrap());
            }
        });
    }

    private void replaceDislikedInDailyMix(Catalog.Song dislikedSong, String dislikedArtist) {
        boolean changed = false;
        java.util.Iterator<RecommendationEngine.RecommendedSong> it = dailyMix.iterator();
        while (it.hasNext()) {
            Catalog.Song s = it.next().song();
            boolean hitSong = dislikedSong != null && Catalog.sameSong(s, dislikedSong);
            boolean hitArtist = dislikedArtist != null && tasteProfile != null && tasteProfile.isArtistDisliked(s.first().artist());
            if (hitSong || hitArtist) {
                it.remove();
                changed = true;
            }
        }
        // Refill from reserve pool without jumping scroll
        while (dailyMix.size() < 25 && !dailyReserve.isEmpty()) {
            RecommendationEngine.RecommendedSong cand = dailyReserve.remove(0);
            if (tasteProfile != null && tasteProfile.isSongDisliked(cand.song())) continue;
            dailyMix.add(cand);
            changed = true;
        }
        if (changed && tasteProfile != null) {
            tasteProfile.saveDailyCache(TasteProfileStore.dayKey(System.currentTimeMillis()), dailyMix, dailyReserve);
            if (page == Page.DAILY_MIX) {
                browseDirty = true;
                renderKeepingScroll();
            }
        }
    }

    private void showTasteProfileSheet() {
        if (tasteProfile == null) return;
        showSheet("口味画像与推荐管理", (dialog, content) -> {
            List<TasteProfileStore.ArtistEntry> tops = tasteProfile.topArtists(12);
            content.addView(label("近期高频偏好歌手（仅存本机）", 13, muted, true), matchWrap());
            gap(content, 8);
            if (tops.isEmpty()) {
                content.addView(label("听几首歌或收藏喜欢的歌曲后，画像将自动生成。", 13, muted, false), matchWrap());
            } else {
                FlowWrapLayout wrap = new FlowWrapLayout(this, dp(8), dp(8));
                for (TasteProfileStore.ArtistEntry a : tops) {
                    TextView chip = single(a.artist(), 12.5f, ink, true);
                    chip.setPadding(dp(11), dp(5), dp(11), dp(5));
                    chip.setBackground(outline(theme.inputBg, 99, line));
                    wrap.addView(chip);
                }
                content.addView(wrap, matchWrap());
            }

            List<String> blockedArtists = tasteProfile.dislikedArtists();
            if (!blockedArtists.isEmpty()) {
                gap(content, 16);
                content.addView(label("已屏蔽歌手（点 × 恢复推荐）", 13, muted, true), matchWrap());
                gap(content, 8);
                for (String ba : blockedArtists) {
                    LinearLayout r = sheetRow("user", ba, "点击右侧 × 取消屏蔽", false, () -> {});
                    Glyph undo = icon("close", "取消屏蔽", muted, () -> {
                        tasteProfile.removeDislikedArtist(ba);
                        dialog.dismiss();
                        if (page == Page.APPEARANCE) render();
                        showTasteProfileSheet();
                    });
                    undo.setGlyphSize(15);
                    r.addView(undo, sized(36, 36));
                    content.addView(r, matchWrap());
                }
            }

            List<String> blockedSongs = tasteProfile.dislikedSongs();
            if (!blockedSongs.isEmpty()) {
                gap(content, 16);
                content.addView(label("已屏蔽单曲（" + blockedSongs.size() + " 首，点 × 恢复）", 13, muted, true), matchWrap());
                gap(content, 8);
                int showLimit = Math.min(10, blockedSongs.size());
                for (int i = 0; i < showLimit; i++) {
                    String key = blockedSongs.get(i);
                    String display = key.replace("|", " · ");
                    LinearLayout r = sheetRow("note", display, "", false, () -> {});
                    Glyph undo = icon("close", "取消屏蔽", muted, () -> {
                        tasteProfile.removeDislikedSong(key);
                        dialog.dismiss();
                        if (page == Page.APPEARANCE) render();
                        showTasteProfileSheet();
                    });
                    undo.setGlyphSize(15);
                    r.addView(undo, sized(36, 36));
                    content.addView(r, matchWrap());
                }
            }

            gap(content, 16);
            TextView resetBtn = pill("重置全部口味画像与屏蔽记录", () -> {
                tasteProfile.resetAll();
                dailyMix.clear();
                dailyReserve.clear();
                dialog.dismiss();
                if (page == Page.APPEARANCE) render();
                Toast.makeText(this, "已重置本地口味画像", Toast.LENGTH_SHORT).show();
            });
            resetBtn.setTextColor(dangerColor);
            resetBtn.setBackground(ripple(theme.dangerSoft, 12));
            content.addView(resetBtn, sized(-1, 44));
        });
    }

    private void renderContinueListening() {
        List<Catalog.Song> recent = playback == null || playback.history() == null
                ? Collections.emptyList() : playback.history().all();
        List<View> quickCards = new ArrayList<>();
        Catalog.Song latestSong = recent.isEmpty() ? null : recent.get(0);
        boolean latestCoveredByPlaylist = false;

        List<View> playlistCards = new ArrayList<>();
        if (!favorites.isEmpty()) {
            if (latestSong != null && favoriteIndex(latestSong) >= 0) latestCoveredByPlaylist = true;
            FrameLayout favIcon = new FrameLayout(this);
            GradientDrawable favBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xffd94338, 0xff82243c});
            favBg.setCornerRadius(dp(8));
            favIcon.setBackground(favBg);
            Glyph heart = new Glyph("heart-fill", 0xF5FFFFFF);
            heart.setGlyphSize(18);
            favIcon.addView(heart, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
            playlistCards.add(buildContinueCard("favorites", favIcon, "我喜欢的音乐", favorites.size() + " 首收藏", () -> enter(Page.FAVORITES)));
        }
        for (String origin : recentPlayedOrigins) {
            if (playlistCards.size() >= 4) break;
            if (origin.startsWith("playlist:") && library != null) {
                String targetId = origin.substring("playlist:".length());
                for (PlaylistLibrary.Playlist pl : library.all()) {
                    if (pl.id().equals(targetId) && !pl.songs().isEmpty()) {
                        if (latestSong != null) {
                            for (Catalog.Song s : pl.songs()) {
                                if (Catalog.sameSong(s, latestSong)) { latestCoveredByPlaylist = true; break; }
                            }
                        }
                        FrameLayout cov = playlistCover(pl, 8);
                        playlistCards.add(buildContinueCard(origin, cov, pl.name(), pl.songs().size() + " 首", () -> {
                            activeList = pl;
                            openTab(Tab.MINE);
                            playlistReturnTab = Tab.DISCOVER;
                        }));
                        break;
                    }
                }
            } else if (origin.startsWith("remote:") && savedRemotePlaylists != null) {
                for (RemotePlaylists.Listing r : savedRemotePlaylists.all()) {
                    if (("remote:" + r.platform() + ":" + r.id()).equals(origin)) {
                        if (origin.equals(activeOriginKey)) latestCoveredByPlaylist = true;
                        FrameLayout cov = artwork(8);
                        setArtwork((ImageView) cov.getChildAt(1), r.artwork());
                        playlistCards.add(buildContinueCard(origin, cov, r.title(), SourcePreferences.shortName(r.platform()), () -> openRemotePlaylist(r)));
                        break;
                    }
                }
            }
        }

        if (latestSong != null && !latestCoveredByPlaylist) {
            FrameLayout art = artwork(8);
            setArtwork((ImageView) art.getChildAt(1), CoverArt.Thumbnail.forSong(latestSong.first()));
            quickCards.add(buildContinueCard("recent", art, "最近播放续播", latestSong.first().title(), () -> {
                activeOriginKey = "recent";
                play(recent, 0, PlaybackOrder.Mode.SEQUENTIAL);
            }));
        }
        for (View card : playlistCards) {
            if (quickCards.size() >= 4) break;
            quickCards.add(card);
        }
        if (quickCards.isEmpty()) return;

        body.addView(label("继续聆听", 17.5f, ink, true));
        gap(body, 10);
        for (int i = 0; i < quickCards.size(); i += 2) {
            LinearLayout pair = row();
            pair.addView(quickCards.get(i), new LinearLayout.LayoutParams(0, dp(56), 1f));
            pair.addView(new View(this), sized(10, 1));
            if (i + 1 < quickCards.size()) {
                pair.addView(quickCards.get(i + 1), new LinearLayout.LayoutParams(0, dp(56), 1f));
            } else {
                pair.addView(new View(this), new LinearLayout.LayoutParams(0, dp(56), 1f));
            }
            body.addView(pair, matchWrap());
            if (i + 2 < quickCards.size()) gap(body, 10);
        }
        gap(body, 18);
    }

    private LinearLayout buildContinueCard(String originKey, View thumb, String title, String sub, Runnable action) {
        LinearLayout card = row();
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(outline(surface, 12, line));
        card.setPadding(dp(7), dp(7), dp(10), dp(7));
        card.addView(thumb, sized(42, 42));
        LinearLayout meta = column();
        meta.setPadding(dp(9), 0, dp(4), 0);
        meta.addView(single(title, 13, ink, true), matchWrap());
        gap(meta, 1);
        meta.addView(single(sub, 11, muted, false), matchWrap());
        card.addView(meta, weight());
        PlayingEqView eq = new PlayingEqView(this, accent);
        eq.setVisibility(View.GONE);
        card.addView(eq, sized(14, 14));
        card.setOnClickListener(v -> action.run());
        attachCardPress(card);
        registerOriginCard(originKey, card, null, eq, true, surface, 12);
        return card;
    }

    private void renderDiscoveryHero() {
        List<Charts.Chart> featured = new ArrayList<>();
        List<String> enabled = SourcePreferences.enabledPlatforms(this);
        for (String pName : enabled) {
            for (Charts.Platform p : Charts.PLATFORMS) {
                if (p.name().equals(pName) && !p.charts().isEmpty()) {
                    featured.add(p.charts().get(0));
                    break;
                }
            }
        }
        // Also include Douyin hot chart if available
        for (Charts.Platform p : Charts.PLATFORMS) {
            if (!enabled.contains(p.name())) continue;
            for (Charts.Chart c : p.charts()) {
                if (c.title().contains("抖音")) {
                    featured.add(c);
                    break;
                }
            }
            if (featured.size() >= 5) break;
        }
        if (featured.isEmpty()) return;
        // Promote currently playing chart card to the front
        if (activeOriginKey != null && activeOriginKey.startsWith("chart:")) {
            for (int i = 1; i < featured.size(); i++) {
                Charts.Chart c = featured.get(i);
                if (("chart:" + c.platform() + ":" + c.id()).equals(activeOriginKey)) {
                    featured.remove(i);
                    featured.add(0, c);
                    break;
                }
            }
        }
        HorizontalScrollView hsv = edgeScroll();
        LinearLayout strip = row();
        int[][] gradients = {
                {0xffd87a4a, 0xff8e3b52, 0xff24192b},
                {0xff2f7d6d, 0xff1d4252, 0xff101d26},
                {0xff5268b8, 0xff2d3866, 0xff121728},
                {0xffc84b3c, 0xff6d2638, 0xff1c1624},
                {0xff8e4c7d, 0xff4b2b52, 0xff1b1224}
        };
        String[] eyebrowPrefixes = {"今日热播", "飙升推荐", "热歌精选", "人气榜单", "全网热播"};
        String[] subtitles = {"全网人气热歌 · 每日更新", "热门新声精选 · 实时同步", "口碑热播曲目 · 点击畅听", "高频点播单曲 · 持续更新", "全网热度风向 · 实时榜"};
        for (int i = 0; i < featured.size(); i++) {
            Charts.Chart chart = featured.get(i);
            int[] g = gradients[i % gradients.length];
            FrameLayout card = new FrameLayout(this);
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, g);
            bg.setCornerRadius(dp(16));
            card.setBackground(bg);
            card.setPadding(dp(14), dp(14), dp(14), dp(14));

            // Top-right real album artwork from chart's #1 track
            FrameLayout heroArt = artwork(11);
            heroArt.setElevation(dp(4));
            ImageView heroImg = (ImageView) heroArt.getChildAt(1);
            FrameLayout.LayoutParams heroArtLp = new FrameLayout.LayoutParams(dp(58), dp(58), Gravity.END | Gravity.TOP);
            card.addView(heroArt, heroArtLp);
            bindChartHeroCover(chart, heroImg);

            LinearLayout meta = column();
            String eyebrow = eyebrowPrefixes[i % eyebrowPrefixes.length] + " · " + SourcePreferences.shortName(chart.platform());
            TextView eyebrowView = single(eyebrow, 10.5f, 0xCCFFFFFF, true);
            eyebrowView.setPadding(0, 0, dp(64), 0);
            meta.addView(eyebrowView);
            meta.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));
            TextView titleView = single(chart.title(), 19, 0xFFFFFFFF, true);
            titleView.setPadding(0, 0, dp(42), 0);
            meta.addView(titleView);
            gap(meta, 2);
            TextView subView = single(subtitles[i % subtitles.length], 12, 0xCCFFFFFF, false);
            subView.setPadding(0, 0, dp(42), 0);
            meta.addView(subView);
            card.addView(meta, new FrameLayout.LayoutParams(-1, -1));

            FrameLayout playBadge = new FrameLayout(this);
            playBadge.setBackground(shape(0x38FFFFFF, 99));
            Glyph playBtn = new Glyph("play", 0xFFFFFFFF);
            playBtn.setGlyphSize(16);
            PlayingEqView heroEq = new PlayingEqView(this, 0xFFFFFFFF);
            heroEq.setVisibility(View.GONE);
            playBadge.addView(playBtn, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
            playBadge.addView(heroEq, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
            card.addView(playBadge, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.END | Gravity.BOTTOM));

            card.setOnClickListener(v -> openFullChart(chart));
            attachCardPress(card);
            registerOriginCard("chart:" + chart.platform() + ":" + chart.id(), card, playBtn, heroEq, false, 0, 16);
            LinearLayout.LayoutParams lp = sized(248, 154);
            if (i > 0) lp.leftMargin = dp(12);
            strip.addView(card, lp);
        }
        hsv.addView(strip, new android.widget.FrameLayout.LayoutParams(-2, -2));
        addEdgeScroll(hsv);
        gap(body, 4);
    }

    private void bindChartHeroCover(Charts.Chart chart, ImageView target) {
        String cachedUrl = chartHeroCoverCache.get(chart);
        if (cachedUrl != null && !cachedUrl.isEmpty()) {
            setArtwork(target, cachedUrl);
            return;
        }
        ChartCache cached = chartCache.get(chart);
        if (cached != null && cached.entries() != null && !cached.entries().isEmpty()) {
            for (Charts.Entry e : cached.entries()) {
                String art = e.song().first().artwork();
                if (art != null && !art.isEmpty()) {
                    chartHeroCoverCache.put(chart, art);
                    setArtwork(target, art);
                    return;
                }
            }
        }
        if (chartHeroCoverCache.containsKey(chart)) return;
        chartHeroCoverCache.put(chart, "");
        providers.execute(() -> {
            try {
                List<Charts.Entry> loaded = Charts.page(chart, 1).items();
                String art = "";
                if (loaded != null) {
                    for (Charts.Entry e : loaded) {
                        String candidate = e.song().first().artwork();
                        if (candidate != null && !candidate.isEmpty()) {
                            art = candidate;
                            break;
                        }
                    }
                }
                if (!art.isEmpty()) {
                    final String url = art;
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing()) return;
                        chartHeroCoverCache.put(chart, url);
                        setArtwork(target, url);
                    });
                }
            } catch (Exception ignored) {
            }
        });
    }

    private void renderPlatforms() {
        LinearLayout strip = row();
        strip.setGravity(Gravity.CENTER_VERTICAL);
        for (int index = 0; index < Charts.PLATFORMS.size(); index++) {
            int selection = index;
            boolean checked = platformIndex == index;
            String fullName = Charts.PLATFORMS.get(index).name();
            String shortName = fullName.replace("音乐", "").trim();
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(dp(4), dp(4), dp(4), dp(4));
            TextView tabBtn = single(shortName, checked ? 15.5f : 14.5f, checked ? ink : muted, checked);
            tabBtn.setContentDescription(fullName);
            tabBtn.setSelected(checked);
            item.addView(tabBtn);
            View indicator = new View(this);
            indicator.setBackground(shape(checked ? accent : Color.TRANSPARENT, 99));
            LinearLayout.LayoutParams indLp = sized(18, 3);
            indLp.topMargin = dp(5);
            item.addView(indicator, indLp);
            item.setOnClickListener(v -> {
                if (platformIndex == selection) return;
                platformIndex = selection;
                homeChart = Charts.PLATFORMS.get(selection).charts().get(0);
                openChart(homeChart, false);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (index > 0) lp.leftMargin = dp(20);
            strip.addView(item, lp);
        }
        body.addView(strip, matchWrap());
        gap(body, 14);
    }

    private boolean handleDiscoveryPullToRefresh(android.view.MotionEvent event) {
        if (page != Page.MAIN || tab != Tab.DISCOVER || pullRefreshBar == null) {
            if (pullActive || (pullRefreshBar != null && pullRefreshBar.getVisibility() == View.VISIBLE)) {
                pullActive = false;
                hidePullRefreshBar();
            }
            return false;
        }
        if (chartLoading && pullRefreshBar.getVisibility() == View.VISIBLE && pullRefreshBar.getLayoutParams().height > 0) return false;
        switch (event.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN -> {
                pullStartX = event.getRawX();
                pullStartY = event.getRawY();
                pullActive = browsePageScroll.getScrollY() == 0;
                pullHapticFired = false;
            }
            case android.view.MotionEvent.ACTION_MOVE -> {
                if (!pullActive && browsePageScroll.getScrollY() == 0
                        && pullRefreshBar.getVisibility() == View.VISIBLE) {
                    pullStartX = event.getRawX();
                    pullStartY = event.getRawY();
                    pullActive = true;
                }
                if (pullActive && browsePageScroll.getScrollY() == 0) {
                    float dx = event.getRawX() - pullStartX;
                    float dy = event.getRawY() - pullStartY;
                    boolean alreadyShowing = pullRefreshBar.getVisibility() == View.VISIBLE;
                    if (!alreadyShowing && Math.abs(dx) > dp(10) && Math.abs(dx) > Math.abs(dy) * 0.85f) {
                        pullActive = false;
                        return false;
                    }
                    if ((alreadyShowing && dy > dp(8)) || (dy > dp(28) && dy > Math.abs(dx) * 1.6f)) {
                        int h = (int) Math.min(dp(68), (dy - dp(24)) * 0.48f);
                        if (h > 0) {
                            setPullRefreshHeight(h);
                            pullRefreshSpinner.setVisibility(View.GONE);
                            boolean ready = h >= dp(54);
                            pullRefreshLabel.setText(ready ? "松开刷新发现页" : "下拉刷新");
                            if (ready && !pullHapticFired) {
                                pullHapticFired = true;
                                pullRefreshBar.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                            } else if (!ready) {
                                pullHapticFired = false;
                            }
                            return true;
                        }
                    }
                }
            }
            case android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                if (pullActive && pullRefreshBar.getVisibility() == View.VISIBLE
                        && pullRefreshBar.getLayoutParams().height > 0) {
                    boolean trigger = event.getActionMasked() == android.view.MotionEvent.ACTION_UP
                            && pullRefreshBar.getLayoutParams().height >= dp(54);
                    pullActive = false;
                    pullHapticFired = false;
                    if (trigger) {
                        setPullRefreshHeight(dp(44));
                        pullRefreshSpinner.setVisibility(View.VISIBLE);
                        pullRefreshLabel.setText("正在刷新…");
                        refreshDiscoveryAll();
                    } else {
                        hidePullRefreshBar();
                    }
                    return trigger;
                }
                pullActive = false;
                pullHapticFired = false;
            }
            default -> {}
        }
        return false;
    }

    private void setPullRefreshHeight(int px) {
        if (pullRefreshBar == null) return;
        if (px <= 0) {
            pullRefreshBar.setVisibility(View.GONE);
            var params = pullRefreshBar.getLayoutParams();
            if (params.height != 0) {
                params.height = 0;
                pullRefreshBar.setLayoutParams(params);
            }
            return;
        }
        if (pullRefreshBar.getVisibility() != View.VISIBLE) {
            pullRefreshBar.setVisibility(View.VISIBLE);
        }
        var params = pullRefreshBar.getLayoutParams();
        if (params.height != px) {
            params.height = px;
            pullRefreshBar.setLayoutParams(params);
        }
    }

    private void hidePullRefreshBar() {
        if (pullRefreshBar == null) return;
        pullRefreshSpinner.setVisibility(View.GONE);
        setPullRefreshHeight(0);
    }

    private void refreshDiscoveryAll() {
        String platform = discoveryPlatform();
        chartDirectories.remove(platform);
        recommendedPlaylists.remove(platform);
        refreshChart();
        root.postDelayed(this::hidePullRefreshBar, 1_100);
    }

    private void empty(String glyph, String title, String detail) {
        LinearLayout content = column();
        content.setGravity(Gravity.CENTER);
        content.setPadding(dp(14), dp(38), dp(14), dp(30));
        Glyph marker = new Glyph(glyph, accent);
        marker.setBackground(shape(soft, 18));
        content.addView(marker, sized(58, 58));
        gap(content, 14);
        TextView heading = label(title, 18, ink, true);
        heading.setGravity(Gravity.CENTER);
        content.addView(heading, matchWrap());
        gap(content, 7);
        TextView hint = label(detail, 14, muted, false);
        hint.setGravity(Gravity.CENTER);
        content.addView(hint, matchWrap());
        body.addView(content, matchWrap());
    }

    private void showLoading(String title) {
        if (title != null && !title.isEmpty()) {
            TextView caption = label(title, 12.5f, muted, false);
            caption.setPadding(dp(4), dp(4), dp(4), dp(6));
            body.addView(caption, matchWrap());
        }
        body.addView(new ShimmerSkeletonView(this, 5, dark), matchWrap());
    }

    private void openChart(Charts.Chart chart, boolean refresh) {
        cancelChartPlay();
        int sequence = ++chartGeneration;
        activeChart = chart;
        chartRows = chartCache.get(chart);
        chartFailed = false;
        chartRefreshFailed = false;
        chartLoading = chartRows == null || refresh || chartIsStale();
        chartRefreshing = chartLoading && chartRows != null;
        pageScroll.scrollTo(0, 0);
        render();
        if (chartLoading) requestChart(chart, sequence, null);
    }

    private boolean chartIsStale() {
        return chartRows == null || SystemClock.elapsedRealtime() - chartRows.loadedAt() >= CHART_REFRESH_INTERVAL;
    }

    private void refreshStaleChart() {
        if (page == Page.MAIN && tab == Tab.DISCOVER && chartIsStale()) refreshChart();
    }

    private void refreshChart() {
        if (activeChart == null || chartLoading || chartPreparing) return;
        chartLoading = true;
        chartRefreshing = true;
        chartRefreshFailed = false;
        chartFailed = false;
        renderKeepingScroll();
        requestChart(activeChart, ++chartGeneration, null);
    }

    private void loadMoreChart() {
        if (activeChart == null || chartRows == null || chartRows.nextPage() == 0 || chartLoading || chartPreparing) return;
        chartLoading = true;
        chartFailed = false;
        renderKeepingScroll();
        requestChart(activeChart, ++chartGeneration, chartRows);
    }

    private void maybeLoadMoreSongs() {
        if (isDestroyed() || isFinishing() || pageScroll.getHeight() <= 0
                || body.isLayoutRequested() || sheet != null && sheet.isShowing()) return;
        if (body.getHeight() - pageScroll.getScrollY() - pageScroll.getHeight() > dp(240)) return;
        if (pendingChunkAppender != null) {
            Runnable nextChunk = pendingChunkAppender;
            pendingChunkAppender = null;
            nextChunk.run();
            return;
        }
        if (page == Page.CHART && !chartFailed) loadMoreChart();
        else if (page == Page.MAIN && tab == Tab.SEARCH && activeRemoteList == null
                && searchFilter == 1 && !results.isEmpty() && results.size() < 200 && !songPagingFailed) {
            searchSongs(searchQuery, searchGeneration, true);
        }
    }

    private void onPageScrolled() {
        scheduleVisibleArtwork();
        maybeLoadMoreSongs();
    }

    private void cancelChartPlay() {
        if (chartPreparing) browseDirty = true;
        chartPreparing = false;
        if (chartPlayTask != null) {
            chartPlayTask.cancel(true);
            chartPlayTask = null;
        }
    }

    private void playChart() {
        if (playback == null || chartPreparing || chartLoading || chartRows == null) return;
        Charts.Chart chart = activeChart;
        ChartCache initial = chartRows;
        if (initial.nextPage() == 0) {
            playChartRows(initial);
            return;
        }
        chartPreparing = true;
        int sequence = ++chartGeneration;
        renderKeepingScroll();
        chartPlayTask = tasks.submit(() -> {
            List<Charts.Entry> entries = new ArrayList<>(initial.entries());
            int next = initial.nextPage();
            try {
                while (next > 0 && !Thread.currentThread().isInterrupted()) {
                    var batch = Charts.page(chart, next);
                    entries.addAll(batch.items());
                    next = batch.more() && !batch.items().isEmpty() ? next + 1 : 0;
                }
            } catch (Exception unavailable) {
                // Keep pages already fetched so a retry can continue from the failed page.
            }
            if (Thread.currentThread().isInterrupted()) return;
            ChartCache complete = new ChartCache(entries, initial.loadedAt(), next);
            runOnUiThread(() -> {
                if (isDestroyed() || sequence != chartGeneration || !chartPreparing) return;
                chartPreparing = false;
                chartPlayTask = null;
                chartFailed = complete.nextPage() > 0;
                chartRows = complete;
                chartCache.put(chart, complete);
                if (tab != Tab.DISCOVER || (page != Page.MAIN && page != Page.CHART)) return;
                if (page == Page.CHART) browseDirty = true;
                renderKeepingScroll();
                if (chartFailed) Toast.makeText(this, "榜单加载不完整，点播放全部重试", Toast.LENGTH_SHORT).show();
                else playChartRows(complete);
            });
        });
    }

    private void playChartRows(ChartCache chart) {
        List<Catalog.Song> playable = available(chart.entries().stream().map(Charts.Entry::song)
                .collect(java.util.stream.Collectors.toList()));
        if (playable.isEmpty()) {
            Toast.makeText(this, "榜单暂无可播放的歌曲", Toast.LENGTH_SHORT).show();
        } else play(playable, 0, PlaybackOrder.Mode.SEQUENTIAL);
    }

    private void requestChart(Charts.Chart chart, int sequence, ChartCache previous) {
        tasks.execute(() -> {
            try {
                int page = previous == null ? 1 : previous.nextPage();
                var found = Charts.page(chart, page);
                List<Charts.Entry> entries = new ArrayList<>();
                if (previous != null) entries.addAll(previous.entries());
                entries.addAll(found.items());
                ChartCache loaded = new ChartCache(entries,
                        previous == null ? SystemClock.elapsedRealtime() : previous.loadedAt(),
                        found.more() && !found.items().isEmpty() ? page + 1 : 0);
                runOnUiThread(() -> acceptChart(chart, sequence, loaded));
            } catch (Exception unavailable) {
                runOnUiThread(() -> acceptChart(chart, sequence, null));
            }
        });
    }

    private void acceptChart(Charts.Chart chart, int sequence, ChartCache loaded) {
        if (isDestroyed() || isFinishing() || sequence != chartGeneration) return;
        if (loaded != null) chartCache.put(chart, loaded);
        if (!chart.equals(activeChart)) return;
        chartRefreshFailed = chartRefreshing && chartRows != null && loaded == null;
        chartLoading = false;
        chartRefreshing = false;
        chartFailed = loaded == null && !chartRefreshFailed;
        if (loaded != null) chartRows = loaded;
        if (tab == Tab.DISCOVER) {
            if (page == Page.CHART && activeChart.equals(homeChart)) {
                browseDirty = true;
                renderKeepingScroll();
            } else if (page == Page.CHART) {
                renderKeepingScroll();
            } else {
                refreshBrowse();
            }
        }
    }

    private void openFullChart(Charts.Chart chart) {
        pushPage(Page.CHART);
        if (chart.equals(activeChart)) render();
        else openChart(chart, false);
    }

    private String discoveryPlatform() { return Charts.PLATFORMS.get(platformIndex).name(); }

    private void renderChartDirectory(boolean preview) {
        List<String> enabled = SourcePreferences.enabledPlatforms(this);
        List<List<Charts.Listing>> perPlatform = new ArrayList<>();
        boolean anyLoading = false;
        boolean allFailed = true;
        for (String p : enabled) {
            DiscoveryFeed<Charts.Listing> feed = chartDirectories.computeIfAbsent(p, key -> new DiscoveryFeed<>());
            if (feed.items.isEmpty() && !feed.failed && feed.nextPage > 0) loadChartDirectory(p, feed);
            if (feed.loading) anyLoading = true;
            if (!feed.failed) allFailed = false;
            List<Charts.Listing> filtered = new ArrayList<>();
            for (Charts.Listing item : feed.items) {
                if (homeChart == null || !item.chart().id().equals(homeChart.id()) || !item.chart().platform().equals(homeChart.platform())) {
                    filtered.add(item);
                }
            }
            if (!filtered.isEmpty()) perPlatform.add(filtered);
        }
        List<Charts.Listing> others = interleaveLists(perPlatform);
        if (preview) {
            gap(body, 20);
            LinearLayout head = row();
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(label("更多榜单", 18, ink, true), weight());
            if (!others.isEmpty()) {
                TextView more = label("全部", 12.5f, accent, true);
                more.setContentDescription("查看更多榜单");
                more.setPadding(dp(8), dp(4), dp(2), dp(4));
                more.setOnClickListener(v -> enter(Page.CHARTS));
                head.addView(more);
            }
            body.addView(head, matchWrap());
            gap(body, 11);
        }
        if (others.isEmpty()) {
            if (allFailed && !anyLoading) discoveryLink("重试加载榜单", () -> {
                for (String p : enabled) loadChartDirectory(p, chartDirectories.computeIfAbsent(p, k -> new DiscoveryFeed<>()));
                renderKeepingScroll();
            });
            else if (anyLoading) showLoading("正在加载更多榜单…");
            else if (!preview) body.addView(label("暂无其他榜单", 14, muted, false), matchWrap());
            return;
        }
        int limit = preview ? Math.min(GRID_PREVIEW_SIZE, others.size()) : others.size();
        List<View> tiles = new ArrayList<>(limit);
        for (Charts.Listing item : others.subList(0, limit)) {
            tiles.add(discoveryTile(item.chart().title(), SourcePreferences.shortName(item.chart().platform()),
                    item.artwork(), () -> openFullChart(item.chart())));
        }
        discoveryGrid(tiles);
    }

    private static <T> List<T> interleaveLists(List<List<T>> groups) {
        List<T> out = new ArrayList<>();
        int max = 0;
        for (List<T> g : groups) max = Math.max(max, g.size());
        for (int i = 0; i < max; i++) {
            for (List<T> g : groups) {
                if (i < g.size()) out.add(g.get(i));
            }
        }
        return out;
    }

    private void loadChartDirectory(String platform, DiscoveryFeed<Charts.Listing> feed) {
        if (feed.loading) return;
        feed.loading = true;
        feed.failed = false;
        providers.execute(() -> {
            List<Charts.Listing> loaded;
            try { loaded = DiscoveryCatalog.charts(platform); }
            catch (Exception unavailable) { loaded = null; }
            List<Charts.Listing> result = loaded;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                feed.loading = false;
                feed.failed = result == null;
                if (result != null) {
                    feed.items.addAll(result);
                    feed.nextPage = 0;
                }
                updateDiscoveryFeed(platform, Page.CHARTS);
            });
        });
    }

    private void renderRecommendations(boolean preview) {
        List<String> enabled = SourcePreferences.enabledPlatforms(this);
        List<List<RemotePlaylists.Listing>> perPlatform = new ArrayList<>();
        boolean anyLoading = false;
        boolean allFailed = true;
        boolean anyMore = false;
        for (String p : enabled) {
            var feed = recommendedPlaylists.computeIfAbsent(p, key -> new DiscoveryFeed<>());
            if (feed.items.isEmpty() && !feed.failed && feed.nextPage > 0) loadRecommendations(p, feed);
            if (feed.loading) anyLoading = true;
            if (!feed.failed) allFailed = false;
            if (feed.nextPage > 0) anyMore = true;
            if (!feed.items.isEmpty()) perPlatform.add(feed.items);
        }
        List<RemotePlaylists.Listing> combined = interleaveLists(perPlatform);
        // Promote currently playing recommended playlist card to the front
        if (activeOriginKey != null && activeOriginKey.startsWith("remote:")) {
            for (int i = 1; i < combined.size(); i++) {
                RemotePlaylists.Listing item = combined.get(i);
                if (("remote:" + item.platform() + ":" + item.id()).equals(activeOriginKey)) {
                    combined.remove(i);
                    combined.add(0, item);
                    break;
                }
            }
        }
        if (preview) {
            gap(body, 20);
            LinearLayout head = row();
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(label("推荐歌单", 18, ink, true), weight());
            TextView more = label("全部", 12.5f, accent, true);
            more.setContentDescription("查看更多歌单");
            more.setPadding(dp(8), dp(4), dp(2), dp(4));
            more.setOnClickListener(v -> enter(Page.RECOMMENDATIONS));
            head.addView(more);
            body.addView(head, matchWrap());
            gap(body, 11);
        }
        int limit = preview ? Math.min(GRID_PREVIEW_SIZE, combined.size()) : combined.size();
        if (preview && limit > 0) {
            HorizontalScrollView hsv = edgeScroll();
            LinearLayout strip = row();
            for (int i = 0; i < limit; i++) {
                RemotePlaylists.Listing list = combined.get(i);
                LinearLayout tile = column();
                FrameLayout cover = artwork(12);
                setArtwork((ImageView) cover.getChildAt(1), list.artwork());
                FrameLayout eqBadge = new FrameLayout(this);
                eqBadge.setBackground(shape(0xCC14161A, 99));
                PlayingEqView plEq = new PlayingEqView(this, 0xFFFFFFFF);
                eqBadge.addView(plEq, new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
                eqBadge.setVisibility(View.GONE);
                FrameLayout.LayoutParams eqBadgeLp = new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.END | Gravity.BOTTOM);
                eqBadgeLp.setMargins(0, 0, dp(6), dp(6));
                cover.addView(eqBadge, eqBadgeLp);
                tile.addView(cover, sized(118, 118));
                gap(tile, 7);
                TextView name = label(list.title(), 13, ink, true);
                name.setMaxLines(2);
                name.setEllipsize(TextUtils.TruncateAt.END);
                tile.addView(name, matchWrap());
                gap(tile, 2);
                String meta = SourcePreferences.shortName(list.platform())
                        + (list.count() > 0 ? " · " + list.count() + " 首" : "");
                tile.addView(single(meta, 11.5f, muted, false), matchWrap());
                tile.setContentDescription(list.title());
                name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                tile.setOnClickListener(v -> {
                    pushPage(Page.DISCOVER_PLAYLIST);
                    loadRemotePlaylist(list);
                });
                attachCardPress(tile);
                registerOriginCard("remote:" + list.platform() + ":" + list.id(), eqBadge, null, plEq, false, 0, 12);
                LinearLayout.LayoutParams lp = sized(118, -2);
                if (i > 0) lp.leftMargin = dp(12);
                strip.addView(tile, lp);
            }
            hsv.addView(strip, new FrameLayout.LayoutParams(-2, -2));
            addEdgeScroll(hsv);
        } else {
            List<View> tiles = new ArrayList<>(limit);
            for (RemotePlaylists.Listing list : combined.subList(0, limit)) {
                String sub = SourcePreferences.shortName(list.platform())
                        + (list.count() > 0 ? " · " + list.count() + " 首" : "");
                tiles.add(discoveryTile(list.title(), sub, list.artwork(), () -> {
                    pushPage(Page.DISCOVER_PLAYLIST);
                    loadRemotePlaylist(list);
                }));
            }
            discoveryGrid(tiles);
        }
        if (anyLoading && (!preview || limit == 0)) showLoading("正在加载推荐歌单…");
        else if (allFailed && (!preview || limit == 0)) {
            discoveryLink("重试加载歌单", () -> {
                for (String p : enabled) loadRecommendations(p, recommendedPlaylists.computeIfAbsent(p, k -> new DiscoveryFeed<>()));
                renderKeepingScroll();
            });
        } else if (!preview && anyMore) {
            discoveryLink("加载更多歌单", () -> {
                for (String p : enabled) loadRecommendations(p, recommendedPlaylists.computeIfAbsent(p, k -> new DiscoveryFeed<>()));
                renderKeepingScroll();
            });
        } else if (!preview && combined.isEmpty()) body.addView(label("暂无推荐歌单", 14, muted, false), matchWrap());
    }

    private void loadRecommendations(String platform, DiscoveryFeed<RemotePlaylists.Listing> feed) {
        if (feed.loading || feed.nextPage == 0) return;
        feed.loading = true;
        feed.failed = false;
        int requested = feed.nextPage;
        providers.execute(() -> {
            Catalog.Page<RemotePlaylists.Listing> loaded;
            try { loaded = DiscoveryCatalog.recommendations(platform, requested); }
            catch (Exception unavailable) { loaded = null; }
            var result = loaded;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                feed.loading = false;
                feed.failed = result == null;
                if (result != null) {
                    var seen = new java.util.HashSet<String>();
                    for (var list : feed.items) seen.add(list.id());
                    for (var list : result.items()) if (seen.add(list.id())) feed.items.add(list);
                    feed.nextPage = result.more() ? requested + 1 : 0;
                }
                updateDiscoveryFeed(platform, Page.RECOMMENDATIONS);
            });
        });
    }

    private void updateDiscoveryFeed(String platform, Page detail) {
        if (tab != Tab.DISCOVER || !SourcePreferences.isEnabled(this, platform)) return;
        if (page == detail || page == Page.MAIN) renderKeepingScroll();
        else browseDirty = true;
    }

    private void discoveryHeading(String title) {
        gap(body, 22);
        body.addView(label(title, 20, ink, true), matchWrap());
        gap(body, 12);
    }

    private void discoveryLink(String title, Runnable action) {
        TextView button = pill(title + "  ›", action);
        button.setContentDescription(title);
        button.setBackground(ripple(soft, 12));
        LinearLayout.LayoutParams bounds = sized(-1, 48);
        bounds.topMargin = dp(6);
        body.addView(button, bounds);
    }

    private View discoveryTile(String title, String subtitle, String address, Runnable action) {
        LinearLayout tile = column();
        FrameLayout cover = artwork(14);
        FrameLayout square = new FrameLayout(this) {
            @Override protected void onMeasure(int width, int height) {
                int w = MeasureSpec.getSize(width);
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY));
            }
        };
        square.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        tile.addView(square, matchWrap());
        gap(tile, 7);
        TextView name = label(title, 13.5f, ink, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(name, matchWrap());
        if (subtitle != null && !subtitle.isEmpty()) {
            gap(tile, 2);
            tile.addView(single(subtitle, 11.5f, muted, false), matchWrap());
        }
        tile.setContentDescription(title);
        name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tile.setOnClickListener(view -> action.run());
        setArtwork((ImageView) cover.getChildAt(1), address);
        return tile;
    }

    private void discoveryGrid(List<View> tiles) {
        for (int start = 0; start < tiles.size(); start += 2) {
            LinearLayout gridRow = row();
            gridRow.setGravity(Gravity.TOP);
            for (int column = 0; column < 2; column++) {
                int index = start + column;
                if (column != 0) gridRow.addView(new View(this), sized(12, 1));
                gridRow.addView(index < tiles.size() ? tiles.get(index) : new View(this), weight());
            }
            body.addView(gridRow, matchWrap());
            gap(body, 12);
        }
    }

    private void renderChart(boolean preview) {
        List<Catalog.Song> tracks = new ArrayList<>();
        List<Integer> ranks = new ArrayList<>();
        if (chartRows != null) {
            int size = chartRows.entries().size();
            int limit = preview ? Math.min(size, CHART_PREVIEW_SIZE) : size;
            for (Charts.Entry entry : chartRows.entries().subList(0, limit)) {
                tracks.add(entry.song());
                ranks.add(entry.rank());
            }
        }

        boolean complete = chartRows != null && chartRows.nextPage() == 0;
        int count = complete ? (int) chartRows.entries().stream().map(Charts.Entry::song).filter(this::canPlay).count() : -1;
        boolean ready = !chartLoading && !chartPreparing && chartRows != null && (!complete || count > 0);

        if (preview) {
            gap(body, 20);
            LinearLayout heroCard = column();
            LinearLayout heroTop = row();
            heroTop.setGravity(Gravity.CENTER_VERTICAL);
            heroTop.addView(single("当下热播", 18, ink, true), weight());
            if (!tracks.isEmpty()) {
                TextView fullLink = label("查看完整榜单", 12.5f, accent, true);
                fullLink.setContentDescription("查看完整榜单");
                fullLink.setPadding(dp(8), dp(4), dp(2), dp(4));
                fullLink.setOnClickListener(v -> openFullChart(activeChart));
                heroTop.addView(fullLink);
            }
            heroCard.addView(heroTop, matchWrap());
            gap(heroCard, 10);

            if (chartLoading && chartRows == null) {
                LinearLayout loadingRow = row();
                ProgressBar progress = new ProgressBar(this);
                progress.setIndeterminateTintList(ColorStateList.valueOf(accent));
                loadingRow.addView(progress, sized(20, 20));
                TextView caption = label("正在加载榜单…", 13, muted, false);
                caption.setPadding(dp(10), 0, 0, 0);
                loadingRow.addView(caption, weight());
                heroCard.addView(loadingRow, sized(-1, 52));
            } else if (chartFailed && chartRows == null) {
                TextView err = label("榜单加载失败，下拉页面重试", 13, muted, false);
                err.setPadding(dp(4), dp(14), dp(4), dp(14));
                heroCard.addView(err, matchWrap());
            } else if (tracks.isEmpty()) {
                TextView emp = label("榜单暂无曲目", 13, muted, false);
                emp.setPadding(dp(4), dp(14), dp(4), dp(14));
                heroCard.addView(emp, matchWrap());
            } else {
                List<Catalog.Song> all = new ArrayList<>();
                for (Charts.Entry entry : chartRows.entries()) all.add(entry.song());
                songsInto(heroCard, tracks, ranks, PlaybackOrder.Mode.SEQUENTIAL, null, all, paper);
            }
            body.addView(heroCard, matchWrap());
            return;
        }

        // Full Chart Detail Page: Immersive Cover Hero Header
        FrameLayout chartCover = artwork(16);
        chartCover.setElevation(dp(10));
        if (!tracks.isEmpty()) {
            setArtwork((ImageView) chartCover.getChildAt(1), CoverArt.Thumbnail.forSong(tracks.get(0).first()));
        }
        String chartSub = activeChart.platform() + (count > 0 ? " · " + count + " 首可播" : " · 实时榜单");
        addImmersiveHero(chartCover, activeChart.title(), chartSub);
        List<Catalog.Song> playableChart = available(tracks);
        addDualPlayActions(playableChart, this::playChart, () -> {
            if (!playableChart.isEmpty()) {
                play(playableChart, new Random().nextInt(playableChart.size()), PlaybackOrder.Mode.SHUFFLE);
            }
        });
        gap(body, 10);

        if (chartLoading && chartRows == null) showLoading("正在加载榜单…");
        else if (chartFailed && chartRows == null) {
            empty("wave", "榜单加载失败", "检查网络后重试。");
            discoveryLink("重新加载", this::refreshChart);
        } else if (tracks.isEmpty()) empty("note", "榜单暂无曲目", "试试其他榜单。");
        else songs(tracks, ranks, PlaybackOrder.Mode.SEQUENTIAL, null);

        if (chartRows != null && chartRows.nextPage() > 0) {
            if (chartLoading) {
                if (!chartRefreshing) showLoading("正在加载更多歌曲…");
            } else discoveryLink(chartFailed ? "重试加载更多" : "加载更多歌曲", this::loadMoreChart);
        }
    }

    private void renderChartTabsInto(LinearLayout container) {
        LinearLayout filters = row();
        List<Charts.Chart> defaults = Charts.PLATFORMS.get(platformIndex).charts();
        for (Charts.Chart chart : defaults) {
            boolean selected = chart.id().equals(activeChart.id());
            TextView chip = single(chart.title(), 12, selected ? accent : muted, true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(10), dp(5), dp(10), dp(5));
            chip.setBackground(ripple(selected ? soft : panelMuted, 99));
            chip.setSelected(selected);
            chip.setContentDescription(chart.title());
            chip.setOnClickListener(view -> {
                if (selected) {
                    if (chartFailed) refreshChart();
                } else {
                    homeChart = chart;
                    openChart(chart, false);
                }
            });
            LinearLayout.LayoutParams cp = sized(-2, 30);
            cp.rightMargin = dp(8);
            filters.addView(chip, cp);
        }
        container.addView(filters, matchWrap());
    }

    private LinearLayout playAllAction(String title, int count, boolean enabled, Runnable action) {
        LinearLayout button = row();
        button.setBackground(ripple(Color.TRANSPARENT, 12));
        Glyph play = new Glyph("play", enabled ? onAccent : muted);
        play.setGlyphSize(19);
        play.setBackground(shape(enabled ? accent : soft, 30));
        button.addView(play, sized(34, 34));
        TextView caption = single(title, 17, enabled ? ink : muted, true);
        LinearLayout.LayoutParams captionBounds = sized(-2, -2);
        captionBounds.leftMargin = dp(12);
        button.addView(caption, captionBounds);
        String description = title;
        if (count >= 0) {
            String countText = getString(R.string.playlist_count, count);
            TextView total = single(countText, 12, muted, false);
            LinearLayout.LayoutParams countBounds = weight();
            countBounds.leftMargin = dp(8);
            button.addView(total, countBounds);
            description += "，" + countText;
        }
        button.setContentDescription(description);
        button.setEnabled(enabled);
        if (enabled) button.setOnClickListener(view -> action.run());
        return button;
    }

    private void playlistSummary(PlaylistLibrary.Playlist list) {
        LinearLayout card = column();
        card.setBackground(outline(surface, 18, line));
        card.setPadding(dp(14), dp(14), dp(12), dp(14));
        LinearLayout summary = row();
        summary.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout cover = playlistCover(list, 14);
        summary.addView(cover, sized(68, 68));
        LinearLayout text = column();
        text.setPadding(dp(14), 0, dp(6), 0);
        text.addView(single(list.name(), 20, ink, true));
        gap(text, 6);
        text.addView(label(getString(R.string.playlist_count, list.songs().size()) + " · 我的歌单", 12, muted, false));
        summary.addView(text, weight());

        LinearLayout topActions = row();
        topActions.setGravity(Gravity.TOP | Gravity.END);
        Glyph renameBtn = icon("edit", "修改歌单名称", muted, () -> namePlaylist(list, renamed -> {
            activeList = renamed;
            render();
        }));
        renameBtn.setGlyphSize(19);
        Glyph deleteBtn = icon("trash", "删除歌单", dangerColor, () -> confirmDeletePlaylist(list));
        deleteBtn.setGlyphSize(19);
        topActions.addView(renameBtn, sized(40, 40));
        topActions.addView(deleteBtn, sized(40, 40));
        summary.addView(topActions, sized(-2, 68));
        card.addView(summary, matchWrap());
        body.addView(card, matchWrap());
    }

    private FrameLayout playlistCover(PlaylistLibrary.Playlist list, int radius) {
        FrameLayout cover = new FrameLayout(this);
        cover.setBackground(shape(panelMuted, radius));
        cover.setClipToOutline(true);
        View artBg = new View(this);
        artBg.setBackground(new PlaylistCoverDrawable(list.name()));
        cover.addView(artBg, new FrameLayout.LayoutParams(-1, -1));
        ImageView art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.addView(art, new FrameLayout.LayoutParams(-1, -1));
        if (!list.songs().isEmpty()) {
            String url = list.songs().get(0).first().artwork();
            if (!url.isEmpty()) setArtwork(art, url);
        }
        return cover;
    }

    private void confirmDeletePlaylist(PlaylistLibrary.Playlist list) {
        showSheet("删除歌单？", (confirm, pane) -> {
            pane.addView(label(list.name(), 15, muted, false));
            gap(pane, 12);
            sheetButtons(pane, confirm, "删除", () -> {
                confirm.dismiss();
                library.delete(list);
                openTab(Tab.MINE);
            });
        });
    }

    private void renderPlaylists() {
        if (activeList != null) {
            renderPlaylist();
            return;
        }
        setPrimaryHeader("我的");

        // Top 2-card shortcut row: "我喜欢的音乐" + "最近播放"
        List<Catalog.Song> recent = playback == null || playback.history() == null
                ? Collections.emptyList() : playback.history().all();
        LinearLayout shortcuts = row();

        // Left: Favorites gradient card
        LinearLayout favCard = column();
        GradientDrawable favBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xffd94338, 0xff82243c});
        favBg.setCornerRadius(dp(16));
        favCard.setBackground(favBg);
        favCard.setPadding(dp(14), dp(14), dp(14), dp(14));
        Glyph favHeart = new Glyph("heart-fill", 0xF5FFFFFF);
        favHeart.setGlyphSize(20);
        favCard.addView(favHeart, sized(24, 24));
        favCard.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));
        favCard.addView(single("我喜欢的音乐", 15.5f, 0xFFFFFFFF, true));
        gap(favCard, 2);
        favCard.addView(single(favorites.size() + " 首收藏", 12, 0xCCFFFFFF, false));
        favCard.setOnClickListener(v -> enter(Page.FAVORITES));
        attachCardPress(favCard);
        shortcuts.addView(favCard, new LinearLayout.LayoutParams(0, dp(104), 1.25f));

        shortcuts.addView(new View(this), sized(12, 1));

        // Right: Recent Plays card with latest track cover
        LinearLayout recCard = column();
        recCard.setBackground(outline(surface, 16, line));
        recCard.setElevation(dp(2));
        recCard.setPadding(dp(14), dp(12), dp(14), dp(14));
        FrameLayout recArt = artwork(9);
        recArt.setElevation(dp(2));
        if (!recent.isEmpty()) {
            setArtwork((ImageView) recArt.getChildAt(1), CoverArt.Thumbnail.forSong(recent.get(0).first()));
        }
        recCard.addView(recArt, sized(38, 38));
        recCard.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));
        recCard.addView(single("最近播放", 15, ink, true));
        gap(recCard, 2);
        recCard.addView(single(recent.isEmpty() ? "暂无记录" : recent.size() + " 首记录", 12, muted, false));
        recCard.setOnClickListener(v -> showRecentHistorySheet());
        attachCardPress(recCard);
        shortcuts.addView(recCard, new LinearLayout.LayoutParams(0, dp(104), 1f));

        body.addView(shortcuts, matchWrap());
        gap(body, 22);

        // "我的歌单" header with "+" button (create blank playlist or import via link)
        LinearLayout listHead = row();
        listHead.setGravity(Gravity.CENTER_VERTICAL);
        listHead.addView(label("我的歌单", 19, ink, true), weight());
        TextView addBtn = single("＋", 18, ink, true);
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setContentDescription("新建或导入歌单");
        addBtn.setBackground(outline(theme.glassBg, 99, theme.glassStroke));
        addBtn.setOnClickListener(v -> showSheet("添加歌单", (dialog, content) -> {
            content.addView(sheetRow("add-list", "新建空白歌单", "自定义名称，手动收藏整理歌曲", false, () -> {
                dialog.dismiss();
                namePlaylist(null, list -> {
                    activeList = null;
                    render();
                    Toast.makeText(this, "已创建歌单「" + list.name() + "」", Toast.LENGTH_SHORT).show();
                });
            }), matchWrap());
            content.addView(sheetRow("link", "粘贴链接导入歌单", "支持网易云、QQ 音乐、酷我分享链接（含短链）", false, () -> {
                dialog.dismiss();
                showImportPlaylistSheet();
            }), matchWrap());
        }));
        listHead.addView(addBtn, sized(38, 38));
        body.addView(listHead, matchWrap());
        gap(body, 12);

        // Minimal filter pills: 全部 / 自建 / 收藏
        LinearLayout filterRow = row();
        String[] filterNames = {"全部", "自建", "收藏"};
        for (int i = 0; i < filterNames.length; i++) {
            final int idx = i;
            boolean active = minePlaylistFilter == i;
            TextView fp = single(filterNames[i], 12.5f, active ? onAccent : ink, active);
            fp.setPadding(dp(14), dp(6), dp(14), dp(6));
            fp.setBackground(active ? shape(accent, 99) : shape(theme.inputBg, 99));
            fp.setOnClickListener(v -> {
                if (minePlaylistFilter != idx) {
                    minePlaylistFilter = idx;
                    render();
                }
            });
            LinearLayout.LayoutParams lp = sized(-2, -2);
            if (i > 0) lp.leftMargin = dp(8);
            filterRow.addView(fp, lp);
        }
        body.addView(filterRow, matchWrap());
        gap(body, 16);

        // 2-Column pure large square cover grid
        List<View> cards = new ArrayList<>();
        List<PlaylistLibrary.Playlist> owned = library.all();
        List<RemotePlaylists.Listing> savedLists = savedRemotePlaylists == null
                ? Collections.emptyList() : savedRemotePlaylists.all();

        if (minePlaylistFilter != 2) {
            for (PlaylistLibrary.Playlist list : owned) {
                LinearLayout tile = column();
                FrameLayout square = new FrameLayout(this) {
                    @Override protected void onMeasure(int width, int height) {
                        int w = MeasureSpec.getSize(width);
                        super.onMeasure(width, MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY));
                    }
                };
                square.addView(playlistCover(list, 14), new FrameLayout.LayoutParams(-1, -1));
                tile.addView(square, matchWrap());
                gap(tile, 7);
                tile.addView(single(list.name(), 14, ink, true), matchWrap());
                gap(tile, 2);
                tile.addView(single(getString(R.string.playlist_count, list.songs().size()), 12, muted, false), matchWrap());
                tile.setOnClickListener(v -> {
                    activeList = list;
                    pageScroll.scrollTo(0, 0);
                    render();
                });
                cards.add(tile);
            }
        }
        if (minePlaylistFilter != 1) {
            for (RemotePlaylists.Listing remote : savedLists) {
                LinearLayout tile = column();
                FrameLayout square = new FrameLayout(this) {
                    @Override protected void onMeasure(int width, int height) {
                        int w = MeasureSpec.getSize(width);
                        super.onMeasure(width, MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY));
                    }
                };
                FrameLayout cover = artwork(14);
                if (!remote.artwork().isEmpty()) setArtwork((ImageView) cover.getChildAt(1), remote.artwork());
                square.addView(cover, new FrameLayout.LayoutParams(-1, -1));
                tile.addView(square, matchWrap());
                gap(tile, 7);
                tile.addView(single(remote.title(), 14, ink, true), matchWrap());
                gap(tile, 2);
                String meta = remote.platform().replace("音乐", "").trim()
                        + (remote.count() > 0 ? " · " + remote.count() + " 首" : "");
                tile.addView(single(meta, 12, muted, false), matchWrap());
                tile.setOnClickListener(v -> {
                    enter(Page.DISCOVER_PLAYLIST);
                    loadRemotePlaylist(remote);
                });
                tile.setOnLongClickListener(v -> {
                    showSheet(remote.title(), (d, c) -> c.addView(sheetRow("trash", "取消收藏该歌单", "", false, () -> {
                        savedRemotePlaylists.remove(remote);
                        d.dismiss();
                        render();
                        Toast.makeText(this, "已取消收藏歌单", Toast.LENGTH_SHORT).show();
                    }), matchWrap()));
                    return true;
                });
                cards.add(tile);
            }
        }

        if (cards.isEmpty()) {
            empty("queue", "暂无歌单", "点右侧「＋」新建一个歌单，或在发现页收藏喜欢的歌单。");
        } else {
            discoveryGrid(cards);
        }
    }

    private void renderPlaylist() {
        PlaylistLibrary.Playlist list = activeList;
        Glyph menuBtn = icon("more", "歌单操作", ink, () -> showSheet(list.name(), (d, c) -> {
            c.addView(sheetRow("edit", "修改歌单名称", "", false, () -> {
                d.dismiss();
                namePlaylist(list, renamed -> {
                    activeList = renamed;
                    render();
                });
            }), matchWrap());
            c.addView(sheetRow("trash", "删除歌单", "", false, () -> {
                d.dismiss();
                confirmDeletePlaylist(list);
            }), matchWrap());
        }));
        setSubHeader("歌单", menuBtn);
        FrameLayout cover = playlistCover(list, 16);
        cover.setElevation(dp(10));
        addImmersiveHero(cover, list.name(), getString(R.string.playlist_count, list.songs().size()) + " · 我的歌单");
        if (list.songs().isEmpty()) {
            empty("queue", "歌单是空的", "从搜索结果或排行榜添加歌曲。");
            return;
        }
        List<Catalog.Song> queue = available(list.songs());
        addDualPlayActions(queue, () -> play(queue, 0, PlaybackOrder.Mode.SEQUENTIAL),
                () -> play(queue, new Random().nextInt(queue.size()), PlaybackOrder.Mode.SHUFFLE));
        gap(body, 12);
        renderFilterableSongs("playlist:" + list.id(), list.songs(), list);
    }

    private void renderFilterableSongs(String scopeKey, List<Catalog.Song> allSongs, PlaylistLibrary.Playlist owner) {
        if (!scopeKey.equals(playlistFilterScope)) {
            playlistFilterScope = scopeKey;
            playlistFilterQuery = "";
            playlistSortMode = ListFilterSort.SORT_DEFAULT;
        }
        LinearLayout bar = row();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, 0, dp(10));

        EditText filterInput = new EditText(this);
        filterInput.setHint("筛选歌名或歌手…");
        filterInput.setSingleLine(true);
        filterInput.setTextSize(13.5f);
        filterInput.setTextColor(ink);
        filterInput.setHintTextColor(muted);
        filterInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        filterInput.setBackground(outline(theme.inputBg, 12, line));
        if (!playlistFilterQuery.isEmpty()) {
            filterInput.setText(playlistFilterQuery);
            filterInput.setSelection(playlistFilterQuery.length());
        }
        bar.addView(filterInput, new LinearLayout.LayoutParams(0, dp(38), 1f));
        bar.addView(new View(this), sized(8, 1));

        TextView sortBtn = single("排序：" + ListFilterSort.sortLabel(playlistSortMode), 12, ink, true);
        sortBtn.setGravity(Gravity.CENTER);
        sortBtn.setPadding(dp(12), dp(7), dp(12), dp(7));
        sortBtn.setBackground(outline(surface, 12, line));
        bar.addView(sortBtn, sized(-2, 38));
        body.addView(bar, matchWrap());

        LinearLayout listContainer = column();
        body.addView(listContainer, matchWrap());

        Runnable rebuildRows = () -> {
            listContainer.removeAllViews();
            List<Catalog.Song> filtered = ListFilterSort.apply(allSongs, playlistFilterQuery, playlistSortMode);
            if (filtered.isEmpty()) {
                listContainer.addView(label("没有匹配的歌曲", 13.5f, muted, false), matchWrap());
            } else {
                songsInto(listContainer, filtered, null, PlaybackOrder.Mode.SEQUENTIAL, owner, filtered, paper);
            }
        };

        sortBtn.setOnClickListener(v -> {
            playlistSortMode = (playlistSortMode + 1) % 3;
            sortBtn.setText("排序：" + ListFilterSort.sortLabel(playlistSortMode));
            rebuildRows.run();
        });
        filterInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String next = s == null ? "" : s.toString();
                if (!next.equals(playlistFilterQuery)) {
                    playlistFilterQuery = next;
                    rebuildRows.run();
                }
            }
        });
        rebuildRows.run();
    }

    private void showSheet(String title, BiConsumer<Dialog, LinearLayout> fill) {
        if (sheet != null) sheet.dismiss();
        outputRows = null;
        sonosRows = null;
        queueRows = null;
        castVolume = null;
        castVolumeValue = null;
        volumeDragging = false;
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout pane = column();
        pane.setPadding(dp(20), dp(10), dp(20), dp(20));
        GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setColor(surface);
        float r = dp(24);
        sheetBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        pane.setBackground(sheetBg);
        View handle = new View(this);
        handle.setBackground(shape(theme.subtle, 99));
        LinearLayout.LayoutParams handleBounds = sized(36, 4);
        handleBounds.gravity = Gravity.CENTER_HORIZONTAL;
        pane.addView(handle, handleBounds);
        gap(pane, 6);
        LinearLayout top = row();
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(label(title, 19, ink, true), weight());
        Glyph closeBtn = icon("close", "关闭", muted, dialog::dismiss);
        closeBtn.setGlyphSize(18);
        closeBtn.setBackground(ripple(panelMuted, 99));
        top.addView(closeBtn, sized(40, 40));
        pane.addView(top, matchWrap());
        gap(pane, 8);
        ScrollView scroll = new ScrollView(this) {
            @Override protected void onMeasure(int width, int height) {
                int limit = dp(getResources().getConfiguration().screenHeightDp * 0.66f);
                if (MeasureSpec.getMode(height) != MeasureSpec.UNSPECIFIED) limit = Math.min(limit, MeasureSpec.getSize(height));
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
            }
        };
        LinearLayout content = column();
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        pane.addView(scroll, matchWrap());
        dialog.setContentView(pane);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(0.48f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.setOnDismissListener(ignored -> {
            if (sourceImportDialog == dialog) {
                if (sourceImportTask != null) sourceImportTask.cancel(true);
                sourceImportTask = null;
                sourceImportDialog = null;
            }
            if (sheet != dialog) return;
            sheet = null;
            outputRows = null;
            sonosRows = null;
            queueRows = null;
            castVolume = null;
            castVolumeValue = null;
            volumeDragging = false;
        });
        sheet = dialog;
        fill.accept(dialog, content);
        window.setWindowAnimations(0);
        pane.setTranslationY(dp(28));
        pane.setAlpha(0f);
        dialog.show();
        window.setLayout(-1, -2);
        pane.animate().translationY(0f).alpha(1f)
                .setDuration(220L)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(2f))
                .start();
    }

    private LinearLayout sheetRow(String glyph, String title, String subtitle, boolean checked, Runnable action) {
        LinearLayout item = row();
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(dp(12), dp(10), dp(10), dp(10));
        item.setBackground(ripple(checked ? soft : Color.TRANSPARENT, 14));
        item.setSelected(checked);
        item.addView(new Glyph(glyph, checked ? accent : muted), sized(34, 38));
        LinearLayout text = column();
        text.setPadding(dp(4), 0, dp(4), 0);
        text.addView(label(title, 15, checked ? accent : ink, true));
        if (!subtitle.isEmpty()) {
            gap(text, 3);
            text.addView(label(subtitle, 12.5f, muted, false));
        }
        item.addView(text, weight());
        if (checked) item.addView(new Glyph("check", accent), sized(28, 36));
        item.setOnClickListener(view -> action.run());
        return item;
    }

    private void songOptions(Catalog.Song song, PlaylistLibrary.Playlist owner) {
        boolean saved = favoriteIndex(song) >= 0;
        Catalog.Track primary = song.first();
        showSheet(primary.title(), (dialog, content) -> {
            String actualSource = playback == null ? "" : playback.replacementSource(song);
            if (!actualSource.isEmpty()) {
                content.addView(label("音源：" + actualSource, 13, muted, false), matchWrap());
            }
            if (canPlay(song)) {
                content.addView(sheetRow("player-queue", "下一首播放", "插入到当前播放队列的下一位", false, () -> {
                    dialog.dismiss();
                    if (playback != null) {
                        Catalog.Song playable = playableSong(song);
                        if (playable != null) {
                            boolean wasEmpty = playback.queue().isEmpty();
                            if (wasEmpty) keepService();
                            boolean inserted = playback.enqueueNext(playable);
                            Toast.makeText(this, inserted ? "已添加到下一首播放" : "该歌曲正在播放中", Toast.LENGTH_SHORT).show();
                        }
                    }
                }), matchWrap());
                content.addView(sheetRow("radio", "以此曲开启漫游", "生成同风格无限续播电台", false, () -> {
                    dialog.dismiss();
                    startPersonalRoaming(song);
                }), matchWrap());
            }
            content.addView(sheetRow(saved ? "heart-fill" : "heart", saved ? "取消收藏" : "收藏歌曲", "", false, () -> {
                dialog.dismiss();
                toggleFavorite(song);
            }), matchWrap());
            content.addView(sheetRow("add-list", owner == null ? "添加到歌单" : "添加到其他歌单", "", false, () -> {
                dialog.dismiss();
                addToPlaylist(song, owner);
            }), matchWrap());
            if (!primary.artist().isEmpty()) {
                content.addView(sheetRow("user", "查看歌手", primary.artist(), false, () -> {
                    dialog.dismiss();
                    showArtistSheet(primary.artist());
                }), matchWrap());
            }
            if (!primary.needsSearch()) {
                content.addView(sheetRow("swap", "切换音源", "查看四平台可用版本与音质", false, () -> {
                    dialog.dismiss();
                    boolean isCurrent = now != null && now.song() != null && Catalog.sameSong(now.song(), song);
                    showTrackSources(isCurrent ? now.song() : song, isCurrent);
                }), matchWrap());
            }
            if (page == Page.PLAYER && playback != null && playback.equalizer() != null) {
                content.addView(sheetRow("sliders", "音效与均衡器 (EQ)", playback.equalizer().summary(), false, () -> {
                    dialog.dismiss();
                    showEqualizerSheet();
                }), matchWrap());
            }
            if (page == Page.DAILY_MIX || (playback != null && playback.isRoaming())) {
                content.addView(sheetRow("ban", "不喜欢 / 减少推荐", "屏蔽本曲或该歌手的后续推荐", false, () -> {
                    dialog.dismiss();
                    showDislikeSheet(song);
                }), matchWrap());
            }
            if (owner != null) content.addView(sheetRow("trash", "从此歌单移除", "", false, () -> {
                dialog.dismiss();
                library.remove(owner, song);
                renderKeepingScroll();
            }), matchWrap());
        });
    }

    private void addToPlaylist(Catalog.Song song, PlaylistLibrary.Playlist exclude) {
        showSheet("添加到歌单", (dialog, content) -> {
            content.addView(sheetRow("add-list", "新建歌单", "", false, () -> {
                dialog.dismiss();
                namePlaylist(null, list -> putInPlaylist(list, song));
            }), matchWrap());
            for (PlaylistLibrary.Playlist list : library.all()) {
                if (list == exclude) continue;
                content.addView(sheetRow("queue", list.name(), getString(R.string.playlist_count, list.songs().size()), false, () -> {
                    dialog.dismiss();
                    putInPlaylist(list, song);
                }), matchWrap());
            }
        });
    }

    private void putInPlaylist(PlaylistLibrary.Playlist list, Catalog.Song song) {
        boolean added = library.add(list, song);
        if (added && tasteProfile != null) tasteProfile.recordPlaylistAdd(song);
        Toast.makeText(this, added ? getString(R.string.playlist_added, list.name()) : "歌曲已在歌单中", Toast.LENGTH_SHORT).show();
        if (added && tab == Tab.MINE) refreshBrowse();
    }

    private void managePlaylist(PlaylistLibrary.Playlist list) {
        showSheet("管理歌单", (dialog, content) -> {
            content.addView(sheetRow("edit", "重命名", "", false, () -> {
                dialog.dismiss();
                namePlaylist(list, renamed -> {
                    activeList = renamed;
                    render();
                });
            }), matchWrap());
            content.addView(sheetRow("trash", "删除歌单", "", false, () -> {
                dialog.dismiss();
                showSheet("删除歌单？", (confirm, pane) -> {
                    pane.addView(label(list.name(), 15, muted, false));
                    gap(pane, 12);
                    sheetButtons(pane, confirm, "删除", () -> {
                        confirm.dismiss();
                        library.delete(list);
                        openTab(Tab.MINE);
                    });
                });
            }), matchWrap());
        });
    }

    private void namePlaylist(PlaylistLibrary.Playlist editing, Consumer<PlaylistLibrary.Playlist> done) {
        showSheet(editing == null ? "新建歌单" : "重命名歌单", (dialog, content) -> {
            EditText name = new EditText(this);
            name.setHint("歌单名称");
            name.setSingleLine(true);
            name.setTextColor(ink);
            name.setHintTextColor(muted);
            name.setPadding(dp(12), 0, dp(12), 0);
            name.setBackground(outline(panelMuted, 12, line));
            name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            name.setImeOptions(EditorInfo.IME_ACTION_DONE);
            if (editing != null) {
                name.setText(editing.name());
                name.setSelection(name.length());
            }
            content.addView(name, sized(-1, 52));
            gap(content, 12);
            Runnable save = () -> {
                String title = name.getText().toString().trim();
                if (title.isEmpty() || title.length() > 40) {
                    name.setError("请输入 1 到 40 个字符");
                    return;
                }
                if (library.all().stream().anyMatch(list -> list != editing && list.name().equalsIgnoreCase(title))) {
                    name.setError("已有同名歌单");
                    return;
                }
                dialog.dismiss();
                done.accept(editing == null ? library.create(title) : library.rename(editing, title));
            };
            name.setOnEditorActionListener((view, action, event) -> {
                if (action != EditorInfo.IME_ACTION_DONE) return false;
                save.run();
                return true;
            });
            sheetButtons(content, dialog, "保存", save);
        });
    }

    private void sheetButtons(LinearLayout pane, Dialog dialog, String title, Runnable action) {
        LinearLayout buttons = row();
        TextView cancel = pill("取消", dialog::dismiss);
        cancel.setBackground(ripple(panelMuted, 12));
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, dp(47), 1));
        TextView confirm = pill(title, action);
        confirm.setTextColor(onAccent);
        confirm.setBackground(ripple(accent, 12));
        LinearLayout.LayoutParams bounds = new LinearLayout.LayoutParams(0, dp(47), 1);
        bounds.leftMargin = dp(8);
        buttons.addView(confirm, bounds);
        pane.addView(buttons, matchWrap());
    }

    private boolean canPlay(Catalog.Song song) {
        return song.tracks().stream().anyMatch(Catalog.Track::hasPlaybackReference);
    }

    private Catalog.Song playableSong(Catalog.Song song) {
        List<Catalog.Track> variants = new ArrayList<>();
        for (Catalog.Track track : song.tracks()) {
            if (track.hasPlaybackReference()) variants.add(track);
        }
        return variants.isEmpty() ? null : new Catalog.Song(variants);
    }

    private List<Catalog.Song> available(List<Catalog.Song> entries) {
        List<Catalog.Song> songs = new ArrayList<>();
        for (Catalog.Song entry : entries) {
            Catalog.Song playable = playableSong(entry);
            if (playable != null) songs.add(playable);
        }
        return songs;
    }

    @Override public void onBackPressed() {
        handleBackNavigation();
    }

    private void handleBackNavigation() {
        if (page != Page.MAIN) {
            Page leaving = page;
            PageReturn previous = pageHistory.poll();
            Page destination = previous == null ? Page.MAIN : previous.page();
            if (leaving == Page.DISCOVER_PLAYLIST) closeRemotePlaylist();
            if (leaving == Page.CHART) {
                cancelChartPlay();
                if (!activeChart.equals(homeChart)) {
                    activeChart = homeChart;
                    chartRows = chartCache.get(homeChart);
                    chartLoading = false;
                    chartRefreshing = false;
                    chartRefreshFailed = false;
                    chartFailed = false;
                    chartGeneration++;
                }
            }
            if (destination == Page.MAIN) {
                returnToBrowse();
                if (browseLayout != null) {
                    browseLayout.animate().cancel();
                    if (leaving == Page.PLAYER) {
                        browseLayout.setScaleX(0.985f);
                        browseLayout.setScaleY(0.985f);
                        browseLayout.setAlpha(0.88f);
                        browseLayout.animate().scaleX(1f).scaleY(1f).alpha(1f)
                                .setDuration(200L)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator(2f))
                                .start();
                    } else {
                        browseLayout.setTranslationX(-dp(14));
                        browseLayout.setAlpha(0.90f);
                        browseLayout.animate().translationX(0f).alpha(1f)
                                .setDuration(180L)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator(2f))
                                .start();
                    }
                }
                if (leaving == Page.PLAYER) syncVisibleSongRows(true);
                browsePageScroll.post(this::refreshStaleChart);
            } else {
                page = destination;
                render();
                if (overlayLayout != null) {
                    overlayLayout.animate().cancel();
                    overlayLayout.setTranslationX(-dp(14));
                    overlayLayout.setAlpha(0.90f);
                    overlayLayout.animate().translationX(0f).alpha(1f)
                            .setDuration(180L)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(2f))
                            .start();
                }
                if (leaving == Page.PLAYER) {
                    syncVisibleSongRows(true);
                } else {
                    int scroll = previous.scroll();
                    overlayPageScroll.post(() -> {
                        if (page == destination) overlayPageScroll.scrollTo(0, scroll);
                    });
                }
            }
        } else if (tab == Tab.SEARCH && activeRemoteList != null) {
            openTab(Tab.SEARCH);
            pageScroll.post(() -> pageScroll.scrollTo(0, searchScroll));
        } else if (tab == Tab.MINE && activeList != null && playlistReturnTab != null) {
            Tab target = playlistReturnTab;
            playlistReturnTab = null;
            activeList = null;
            openTab(target);
        } else if (inDetail()) openTab(tab);
        else if (tab != Tab.DISCOVER) openTab(Tab.DISCOVER);
        else finish();
    }

    private void songs(List<Catalog.Song> list) {
        songs(list, null, PlaybackOrder.Mode.SEQUENTIAL, null);
    }

    private void songs(List<Catalog.Song> list, List<Integer> ranks, PlaybackOrder.Mode mode, PlaylistLibrary.Playlist owner) {
        songs(list, ranks, mode, owner, list);
    }

    private void songs(List<Catalog.Song> list, List<Integer> ranks, PlaybackOrder.Mode mode,
                       PlaylistLibrary.Playlist owner, List<Catalog.Song> queue) {
        songsInto(body, list, ranks, mode, owner, queue, paper);
    }

    private void songsInto(LinearLayout container, List<Catalog.Song> list, List<Integer> ranks,
                           PlaybackOrder.Mode mode, PlaylistLibrary.Playlist owner, List<Catalog.Song> queue, int rowBg) {
        final int chunkSize = 50;
        if (list.size() > chunkSize) {
            renderChunkedSongList(container, list, ranks, mode, owner, queue, rowBg, 0, chunkSize);
            return;
        }
        songsIntoOffset(container, list, ranks, mode, owner, queue, rowBg, 0);
    }

    private void renderChunkedSongList(LinearLayout container, List<Catalog.Song> list, List<Integer> ranks,
                                       PlaybackOrder.Mode mode, PlaylistLibrary.Playlist owner,
                                       List<Catalog.Song> queue, int rowBg, int start, int chunkSize) {
        int end = Math.min(list.size(), start + chunkSize);
        List<Catalog.Song> slice = list.subList(start, end);
        List<Integer> rankSlice = ranks == null ? null : ranks.subList(start, Math.min(ranks.size(), end));
        songsIntoOffset(container, slice, rankSlice, mode, owner, queue, rowBg, start);
        if (end < list.size()) {
            int remaining = list.size() - end;
            TextView moreHint = label("继续下滑加载更多（剩余 " + remaining + " 首）", 12.5f, muted, false);
            moreHint.setGravity(Gravity.CENTER);
            moreHint.setPadding(dp(12), dp(14), dp(12), dp(14));
            Runnable loadNext = () -> {
                container.removeView(moreHint);
                renderChunkedSongList(container, list, ranks, mode, owner, queue, rowBg, end, chunkSize);
            };
            moreHint.setOnClickListener(v -> {
                if (pendingChunkAppender == loadNext) pendingChunkAppender = null;
                loadNext.run();
            });
            container.addView(moreHint, matchWrap());
            pendingChunkAppender = loadNext;
        }
    }

    private void songsIntoOffset(LinearLayout container, List<Catalog.Song> list, List<Integer> ranks,
                                 PlaybackOrder.Mode mode, PlaylistLibrary.Playlist owner, List<Catalog.Song> queue,
                                 int rowBg, int queueIndexOffset) {
        List<SongRowBinding> targetBindings = (body == browseBody) ? browseRowBindings : overlayRowBindings;
        for (int i = 0; i < list.size(); i++) {
            int index = queueIndexOffset + i;
            Catalog.Song song = list.get(i);
            Catalog.Track track = song.first();
            boolean enabled = track.needsSearch() || canPlay(song);
            LinearLayout line = row();
            line.setMinimumHeight(dp(60));
            line.setPadding(dp(6), dp(7), dp(2), dp(7));
            if (ranks != null && i < ranks.size()) {
                int rankVal = ranks.get(i);
                TextView rank = label(String.format(Locale.ROOT, "%02d", rankVal), 13,
                        enabled && rankVal <= 3 ? accent : muted, true);
                line.addView(rank, sized(26, -2));
            }
            FrameLayout cover = artwork(9);
            setArtwork((ImageView) cover.getChildAt(1), CoverArt.Thumbnail.forSong(song));
            line.addView(cover, sized(46, 46));

            boolean isCurrentSong = now != null && now.song() != null && Catalog.sameSong(now.song(), song);
            boolean isCurrentlyPlaying = isCurrentSong && now.state() == PlaybackState.STATE_PLAYING;
            LinearLayout details = column();
            details.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout titleRow = row();
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            PlayingEqView eq = new PlayingEqView(this, accent);
            eq.setPlaying(isCurrentlyPlaying);
            eq.setVisibility(isCurrentSong ? View.VISIBLE : View.GONE);
            LinearLayout.LayoutParams eqLp = sized(14, 14);
            eqLp.rightMargin = dp(6);
            titleRow.addView(eq, eqLp);
            TextView titleView = single(track.title(), 15, isCurrentSong ? accent : (enabled ? ink : muted), true);
            titleRow.addView(titleView, weight());
            details.addView(titleRow, matchWrap());
            gap(details, 3);
            LinearLayout subRow = row();
            subRow.setGravity(Gravity.CENTER_VERTICAL);
            if (!enabled) {
                subRow.addView(rowTag("暂不可播", muted, theme.inputBg));
            } else if (hasLosslessVariant(song)) {
                subRow.addView(rowTag("无损", accent, soft));
            }
            List<String> platLabels = songPlatformNames(song);
            for (int p = 0; p < Math.min(platLabels.size(), 3); p++) {
                subRow.addView(rowTag(platLabels.get(p), muted, theme.inputBg));
            }
            if (platLabels.size() > 3) {
                subRow.addView(rowTag("+" + (platLabels.size() - 3), muted, theme.inputBg));
            }
            String artistName = track.artist().isEmpty() ? SourcePreferences.shortName(track.source()) : track.artist();
            subRow.addView(single(artistName, 12, muted, false), weight());
            details.addView(subRow, matchWrap());
            LinearLayout.LayoutParams detailSpace = weight();
            detailSpace.leftMargin = dp(11);
            line.addView(details, detailSpace);

            Glyph more = icon("more", "歌曲选项", muted, () -> songOptions(song, owner));
            if (!enabled && owner == null && page != Page.FAVORITES) more.setVisibility(View.INVISIBLE);
            line.addView(more, sized(42, 46));
            boolean hasSwipeWrap = owner != null || page == Page.FAVORITES;
            int effectiveRowBg = isCurrentSong ? soft : rowBg;
            if (enabled) {
                line.setBackground(ripple(effectiveRowBg, 13));
                line.setOnClickListener(view -> play(queue, index, mode));
            } else {
                line.setEnabled(false);
                cover.setAlpha(.45f);
            }
            if (owner != null) {
                line.setBackgroundColor(effectiveRowBg);
                container.addView(new SwipeRevealLayout(this, line, "移除", dangerColor, Color.WHITE, () -> {
                    library.remove(owner, song);
                    renderKeepingScroll();
                    Toast.makeText(this, "已从歌单移除", Toast.LENGTH_SHORT).show();
                }), matchWrap());
            } else if (page == Page.FAVORITES) {
                line.setBackgroundColor(effectiveRowBg);
                container.addView(new SwipeRevealLayout(this, line, "取消收藏", dangerColor, Color.WHITE, () -> {
                    toggleFavorite(song);
                    Toast.makeText(this, "已取消收藏", Toast.LENGTH_SHORT).show();
                }), matchWrap());
            } else {
                container.addView(line, matchWrap());
            }
            targetBindings.add(new SongRowBinding(song, line, titleView, eq, rowBg, enabled, hasSwipeWrap));
            if (i + 1 < list.size()) {
                gap(container, 2);
            }
        }
    }

    private void syncVisibleSongRows(boolean scrollToActive) {
        Catalog.Song currentSong = now == null ? null : now.song();
        boolean playing = now != null && now.state() == PlaybackState.STATE_PLAYING;
        updateRowBindings(browseRowBindings, currentSong, playing);
        updateRowBindings(overlayRowBindings, currentSong, playing);
        syncOriginCards();
        if (scrollToActive && currentSong != null && page != Page.PLAYER && pageScroll != null) {
            List<SongRowBinding> visible = (page == Page.MAIN) ? browseRowBindings : overlayRowBindings;
            scrollToActiveRow(visible, currentSong);
        }
    }

    private void updateRowBindings(List<SongRowBinding> bindings, Catalog.Song currentSong, boolean playing) {
        for (SongRowBinding b : bindings) {
            boolean isCurrent = currentSong != null && Catalog.sameSong(currentSong, b.song());
            boolean isPlaying = isCurrent && playing;
            b.eq().setVisibility(isCurrent ? View.VISIBLE : View.GONE);
            b.eq().setPlaying(isPlaying);
            b.titleView().setTextColor(isCurrent ? accent : (b.enabled() ? ink : muted));
            int effectiveBg = isCurrent ? soft : b.baseBg();
            if (b.hasSwipeWrap()) {
                b.row().setBackgroundColor(effectiveBg);
            } else if (b.enabled()) {
                b.row().setBackground(ripple(effectiveBg, 13));
            }
        }
    }

    private void scrollToActiveRow(List<SongRowBinding> bindings, Catalog.Song currentSong) {
        SongRowBinding match = null;
        for (SongRowBinding b : bindings) {
            if (Catalog.sameSong(currentSong, b.song())) {
                match = b;
                break;
            }
        }
        if (match == null) return;
        final View targetRow = match.row();
        final ScrollView scroller = pageScroll;
        final LinearLayout contentRoot = body;
        scroller.post(() -> {
            if (isDestroyed() || page == Page.PLAYER || !targetRow.isAttachedToWindow()) return;
            int y = 0;
            View cur = targetRow;
            while (cur != null && cur != contentRoot && cur.getParent() instanceof View parent) {
                y += cur.getTop();
                cur = parent;
            }
            if (cur != contentRoot) return;
            int viewportH = scroller.getHeight();
            int targetY = Math.max(0, y - viewportH / 3);
            scroller.smoothScrollTo(0, targetY);
        });
    }

    private FrameLayout artwork(int radius) {
        FrameLayout cover = new FrameLayout(this);
        cover.setBackground(shape(panelMuted, radius));
        cover.setClipToOutline(true);
        cover.addView(new Glyph("note", accent), new FrameLayout.LayoutParams(-1, -1));
        ImageView art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.addView(art, new FrameLayout.LayoutParams(-1, -1));
        return cover;
    }

    private void setArtwork(ImageView view, String url) {
        setArtwork(view, new CoverArt.Thumbnail(ChineseSources.artworkUrl(url), ""));
    }

    private void setArtwork(ImageView view, CoverArt.Thumbnail request) {
        view.setTag(request);
        view.setImageDrawable(null);
        if (request.url().isEmpty() && request.songRef().isEmpty()) return;

        Bitmap cached = CoverArt.cachedThumbnail(request);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        artworkToLoad.put(view, request);
    }

    private void scheduleVisibleArtwork() {
        if (artworkToLoad.isEmpty()) return;
        root.removeCallbacks(artworkPrefetch);
        root.postOnAnimation(artworkPrefetch);
    }

    private void loadVisibleArtwork() {
        if (isDestroyed() || pageScroll == null || pageScroll.getHeight() == 0) return;
        int[] position = new int[2];
        pageScroll.getLocationOnScreen(position);
        int start = position[1] - dp(100);
        int end = position[1] + pageScroll.getHeight() + dp(140);
        var iterator = artworkToLoad.entrySet().iterator();
        while (iterator.hasNext()) {
            var waiting = iterator.next();
            ImageView view = waiting.getKey();
            if (view == null || !view.isAttachedToWindow()) {
                iterator.remove();
                continue;
            }
            if (!view.isShown()) continue;
            view.getLocationOnScreen(position);
            if (position[1] >= end || position[1] + view.getHeight() <= start) continue;
            CoverArt.Thumbnail request = waiting.getValue();
            iterator.remove();
            if (request.equals(view.getTag())) requestArtwork(view, request);
        }
    }

    private void requestArtwork(ImageView view, CoverArt.Thumbnail request) {
        Bitmap cached = CoverArt.cachedThumbnail(request);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        var waiters = pendingArtwork.get(request);
        if (waiters != null) {
            waiters.removeIf(reference -> reference.get() == null);
            waiters.add(new WeakReference<>(view));
            return;
        }
        waiters = new ArrayList<>();
        waiters.add(new WeakReference<>(view));
        pendingArtwork.put(request, waiters);
        artwork.execute(() -> {
            Bitmap bitmap;
            try {
                bitmap = CoverArt.loadThumbnail(request);
            } catch (Exception unavailable) {
                bitmap = null;
            }
            Bitmap loaded = bitmap;
            runOnUiThread(() -> {
                var targets = pendingArtwork.remove(request);
                if (isDestroyed() || loaded == null || targets == null) return;
                for (var reference : targets) {
                    ImageView target = reference.get();
                    if (target != null && request.equals(target.getTag())) target.setImageBitmap(loaded);
                }
            });
        });
    }

    private void showOutputs() {
        connectSavedDlnaDevices();
        for (Renderer.Device d : resolvedDlna.values()) probeDeviceOccupancy(d);
        for (Renderer.Device d : outputs) probeDeviceOccupancy(d);
        showSheet("播放设备", (dialog, content) -> {
            outputRows = content;
            renderOutputs();
        });
        if (!scanComplete || SystemClock.elapsedRealtime() - scannedAt >= 30_000) {
            scanOutputs();
        }
    }

    private void connectSavedDlnaDevices() {
        if (savedDlnaList.isEmpty() || checkingSonos) return;
        List<SavedDlna> snapshot = new ArrayList<>(savedDlnaList);
        checkingSonos = true;
        renderOutputs();
        tasks.execute(() -> {
            Map<String, Renderer.Device> connected = new HashMap<>();
            for (SavedDlna item : snapshot) {
                Renderer.Device device = lookupDlna(item.location());
                if (device != null) connected.put(savedDlnaKey(item), device);
            }
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                checkingSonos = false;
                resolvedDlna.clear();
                resolvedDlna.putAll(connected);
                savedSonos = connected.values().stream().findFirst().orElse(null);
                for (Renderer.Device d : connected.values()) probeDeviceOccupancy(d);
                renderOutputs();
            });
        });
    }

    private void scanOutputs() {
        if (scanning) return;
        scanning = true;
        scanComplete = false;
        renderOutputs();
        renderSonosSetup();
        tasks.execute(() -> {
            List<Renderer.Device> found;
            try { found = Renderer.discover(this); }
            catch (Exception unavailable) { found = Collections.emptyList(); }
            List<Renderer.Device> devices = found;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                scanning = false;
                scanComplete = true;
                scannedAt = SystemClock.elapsedRealtime();
                outputs = devices;
                for (Renderer.Device d : devices) probeDeviceOccupancy(d);
                renderOutputs();
                renderSonosSetup();
            });
        });
    }

    private void probeDeviceOccupancy(Renderer.Device device) {
        if (device == null) return;
        String key = deviceKey(device);
        String ourUri = playback == null ? "" : playback.activeRemoteUri();
        providers.execute(() -> {
            String label = "";
            try {
                Renderer.Device coordinator = Renderer.coordinator(device);
                Renderer.State remote = Renderer.state(coordinator);
                label = Renderer.occupancyLabel(remote, ourUri);
            } catch (Exception ignored) {}
            String result = label;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                String prev = deviceOccupancy.put(key, result);
                if (!result.equals(prev) && outputRows != null) renderOutputs();
            });
        });
    }

    private static String deviceKey(Renderer.Device device) {
        return device.id() != null && !device.id().isEmpty() ? device.id() : device.transport().toString();
    }

    private void renderOutputs() {
        if (outputRows == null) return;
        outputRows.removeAllViews();
        Renderer.Device selected = now == null ? null : now.output();
        outputRows.addView(sheetRow("device", "本机", "在手机上播放", selected == null, () -> chooseOutput(null)), matchWrap());
        java.util.Set<String> shownKeys = new java.util.HashSet<>();
        for (SavedDlna saved : savedDlnaList) {
            String key = savedDlnaKey(saved);
            Renderer.Device live = resolvedDlna.get(key);
            if (live == null) {
                for (Renderer.Device d : outputs) {
                    if ((!saved.id().isEmpty() && saved.id().equals(d.id())) || saved.location().equals(d.location())) {
                        live = d;
                        break;
                    }
                }
            }
            if (live != null) {
                shownKeys.add(deviceKey(live));
                String busy = deviceOccupancy.getOrDefault(deviceKey(live), "");
                int lastVol = playback == null ? -1 : playback.rememberedVolume(live);
                String volHint = lastVol >= 0 ? " · 上次音量 " + lastVol + "%" : "";
                String sub = busy.isEmpty()
                        ? "已保存 · " + live.location().getHost() + volHint
                        : "已占用 · " + busy + "（点击可接管）";
                Renderer.Device target = live;
                outputRows.addView(sheetRow("cast", live.name(), sub,
                        sameDevice(live, selected), () -> chooseOutput(target)), matchWrap());
            } else {
                String detail = checkingSonos ? "正在连接 " + saved.location().getHost() + "…" : "设备离线，点此重试";
                outputRows.addView(sheetRow("cast", saved.name(), detail,
                        false, this::connectSavedDlnaDevices), matchWrap());
            }
        }
        if (selected != null && !shownKeys.contains(deviceKey(selected))
                && outputs.stream().noneMatch(device -> sameDevice(device, selected))) {
            shownKeys.add(deviceKey(selected));
            outputRows.addView(sheetRow("cast", selected.name(), "局域网音响", true, () -> chooseOutput(selected)), matchWrap());
        }
        for (Renderer.Device device : outputs) {
            if (shownKeys.contains(deviceKey(device))) continue;
            shownKeys.add(deviceKey(device));
            boolean checked = sameDevice(device, selected);
            String busy = deviceOccupancy.getOrDefault(deviceKey(device), "");
            int lastVol = playback == null ? -1 : playback.rememberedVolume(device);
            String volHint = lastVol >= 0 ? " · 上次音量 " + lastVol + "%" : "";
            String sub = busy.isEmpty() ? device.model() + volHint : "已占用 · " + busy;
            outputRows.addView(sheetRow("cast", device.name(), sub, checked, () -> chooseOutput(device)), matchWrap());
        }
        castVolume = null;
        castVolumeValue = null;
        if (selected != null) {
            gap(outputRows, 10);
            LinearLayout caption = row();
            caption.addView(label("音响音量", 14, ink, true), weight());
            castVolumeValue = label("", 13, muted, false);
            caption.addView(castVolumeValue);
            outputRows.addView(caption, matchWrap());
            castVolume = new SeekBar(this);
            castVolume.setContentDescription("音响音量");
            castVolume.setMax(100);
            castVolume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                    if (fromUser && castVolumeValue != null) castVolumeValue.setText(getString(R.string.volume_percent, value));
                }
                @Override public void onStartTrackingTouch(SeekBar bar) { volumeDragging = true; }
                @Override public void onStopTrackingTouch(SeekBar bar) {
                    volumeDragging = false;
                    if (playback != null) playback.changeVolume(bar.getProgress());
                }
            });
            outputRows.addView(castVolume, sized(-1, 40));
            updateVolume();
        }
        if (scanning) {
            gap(outputRows, 10);
            outputRows.addView(label("正在查找同一 Wi-Fi 下的音响…", 14, muted, false), matchWrap());
        } else {
            if (scanComplete && outputs.isEmpty() && selected == null && sonosAddress == null) {
                gap(outputRows, 10);
                outputRows.addView(label("未找到局域网音响。确认手机与 Sonos 在同一 Wi-Fi。", 14, muted, false), matchWrap());
            }
            outputRows.addView(sheetRow("search", sonosAddress == null ? "重新查找" : "查找其他设备",
                    "", false, this::scanOutputs), matchWrap());
        }
    }

    private static boolean sameDevice(Renderer.Device first, Renderer.Device second) {
        return first != null && second != null
                && (first.transport().equals(second.transport()) || !first.id().isEmpty() && first.id().equals(second.id()));
    }

    private void chooseOutput(Renderer.Device device) {
        if (playback == null) return;
        if (now != null && now.track() != null) keepService();
        playback.chooseOutput(device);
    }

    private void updateVolume() {
        if (castVolume == null || now == null || volumeDragging) return;
        int volume = now.volume();
        castVolume.setEnabled(volume >= 0);
        castVolumeValue.setText(volume >= 0 ? getString(R.string.volume_percent, volume) : "暂不可用");
        if (volume >= 0) castVolume.setProgress(volume);
    }

    private void showPlayback(PlaybackService.Snapshot snapshot) {
        PlaybackService.Snapshot previous = now;
        now = snapshot;
        Catalog.Track track = snapshot.track();
        boolean active = snapshot.state() == PlaybackState.STATE_PLAYING || snapshot.state() == PlaybackState.STATE_BUFFERING;
        setTextIfChanged(dockTitle, track == null ? "播放设备" : track.title());
        String subtitle = track == null ? "手机" : track.artist();
        if (snapshot.output() != null) subtitle = subtitle.isEmpty() ? snapshot.output().name() : subtitle + " · " + snapshot.output().name();
        if (snapshot.state() == PlaybackState.STATE_BUFFERING) subtitle = "正在连接…";
        setTextIfChanged(dockSubtitle, snapshot.message().isEmpty() ? subtitle : snapshot.message());
        dockPlay.setVisibility(track != null ? View.VISIBLE : View.GONE);
        dockNext.setVisibility(track != null ? View.VISIBLE : View.GONE);
        dockNext.setEnabled(snapshot.hasNext());
        float ratio = snapshot.duration() <= 0 ? 0f : snapshot.position() / (float) snapshot.duration();
        dockPlay.change(active ? "pause" : "play", active ? "暂停" : "播放");
        boolean casting = snapshot.output() != null;
        int orbitColor = casting ? sonosColor : accent;
        dock.setOrbitColors(orbitColor, Color.argb(28, Color.red(orbitColor), Color.green(orbitColor), Color.blue(orbitColor)));
        dock.setOrbitProgress(ratio, track != null);
        dockSubtitle.setTextColor(casting ? sonosColor : muted);
        if (dockCast != null) {
            dockCast.change(casting ? "casting" : "cast", "选择播放设备");
            dockCast.recolor(casting ? sonosColor : muted);
        }
        updateChrome();
        if (previous == null || previous.artwork() != snapshot.artwork()) dockArt.setImageBitmap(snapshot.artwork());
        syncOutputPill(globalOutputPill, globalOutputPillDot, globalOutputPillLabel, false);
        if (previous == null || !java.util.Objects.equals(previous.output(), snapshot.output())) {
            renderOutputs();
        } else updateVolume();
        if (queueRows != null && (previous == null || previous.index() != snapshot.index()
                || previous.mode() != snapshot.mode())) {
            renderQueueRows();
        }
        if (track != null) prefetchLyrics(track);
        boolean songChanged = previous == null || previous.song() == null || snapshot.song() == null
                || !Catalog.sameSong(previous.song(), snapshot.song());
        boolean stateChanged = previous == null || previous.state() != snapshot.state();
        if (songChanged || stateChanged) {
            syncVisibleSongRows(songChanged);
        }
        if (page == Page.PLAYER) {
            if (track != null && playerTitle == null) render();
            else updatePlayer();
        }
    }

    private Catalog.Track lyricsTargetTrack(Catalog.Track fallbackTrack) {
        if (playback != null) {
            Catalog.Track active = playback.activeAudioTrack();
            if (active != null && !active.title().isEmpty()) return active;
        }
        return fallbackTrack;
    }

    private void prefetchLyrics(Catalog.Track track) {
        Catalog.Track target = lyricsTargetTrack(track);
        long actualDuration = now != null && now.duration() > 0 ? now.duration() : target.duration();
        String key = Lyrics.cacheKey(target);
        if (Lyrics.cached(key) != null || key.equals(prefetchedLyricsKey)) return;
        prefetchedLyricsKey = key;
        lyricsPool.execute(() -> {
            Lyrics.Document fetched;
            try {
                fetched = Lyrics.fetch(target, actualDuration);
            } catch (Throwable ignored) {
                fetched = Lyrics.Document.EMPTY;
            }
            Lyrics.Document doc = fetched;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || playerLyricsView == null) return;
                if (now != null && now.track() != null && key.equals(Lyrics.cacheKey(lyricsTargetTrack(now.track())))) {
                    lyricsTrackKey = key;
                    playerLyricsView.setDocument(doc, now.position());
                }
            });
        });
    }

    private void showPlayer() {
        if (now == null || now.track() == null || page == Page.PLAYER) return;
        if (sheet != null) sheet.dismiss();
        enter(Page.PLAYER);
    }

    private void renderPlayer() {
        playerFooter.removeAllViews();
        playerTitle = null;
        playerCover = null;
        playerCoverStage = null;
        playerLyricsContainer = null;
        playerLyricsArt = null;
        playerLyricsTitle = null;
        playerLyricsArtist = null;
        playerLyricsView = null;
        playerLyricsOffsetLabel = null;
        playerLyricsTransToggle = null;
        lyricsTrackKey = "";
        playerIdentity = null;
        playerVinyl = null;
        playerWaveSeek = null;
        playerSourceRibbon = null;
        playerSourceText = null;
        playerSonosInline = null;
        renderPlayerHeader();
        playerBackdrop = new PlayerBackdrop(paper, accent, dark);
        root.setBackground(playerBackdrop);
        if (now == null || now.track() == null) {
            empty("note", "暂无正在播放的歌曲", "从发现、搜索或歌单开始播放。");
            return;
        }
        final int pInk = 0xF5FFFFFF;
        final int pMuted = 0xB8FFFFFF;
        final int pSubtle = 0x7AFFFFFF;
        final int pGlass = 0x24FFFFFF;
        final int pGlassStroke = 0x36FFFFFF;

        Configuration config = getResources().getConfiguration();
        boolean shortScreen = config.screenHeightDp < 460 && config.screenWidthDp >= 480;
        boolean compact = config.screenWidthDp < 350 || shortScreen;
        int inset = shortScreen ? 24 : Math.max(compact ? 20 : 26, (config.screenWidthDp - 420) / 2);
        int coverSize = shortScreen ? Math.max(150, Math.min(220, config.screenHeightDp - 140))
                : Math.min(324, Math.max(220, config.screenWidthDp - 2 * inset));
        int tallSpace = Math.max(0, config.screenHeightDp - 620);
        playerIdentityGap = dp(16);
        body.setPadding(dp(inset), dp(shortScreen ? 4 : 10), dp(inset), dp(6));
        body.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        playerFooter.setPadding(dp(inset), 0, dp(inset), dp(shortScreen ? 10 : 18 + Math.min(32, tallSpace / 5)));

        // Pure Large-Rounded Square Album Cover (Apple Music / Salt Player)
        // Supports tap-for-lyrics, horizontal swipe-to-skip with damping, and pull-down-to-dismiss
        FrameLayout coverCard = artwork(18);
        coverCard.setBackground(shape(0x26000000, 18));
        coverCard.setElevation(dp(18));
        attachPlayerCoverGestures(coverCard, true);
        playerArt = (ImageView) coverCard.getChildAt(1);
        playerCover = coverCard;
        playerCoverLimit = dp(coverSize);
        playerArtwork = null;
        playerCoverScaledUp = true;
        LinearLayout.LayoutParams artBounds = sized(coverSize, coverSize);
        artBounds.gravity = Gravity.CENTER_HORIZONTAL;

        playerLyricsView = new LyricsView(this);
        playerLyricsView.setPalette(pInk, pMuted, pInk);
        playerLyricsView.setShowTranslation(lyricsShowTranslation);
        playerLyricsView.setOnTapListener(() -> setPlayerLyricsMode(false, true));
        playerLyricsView.setOnSeekListener(targetMs -> {
            if (playback != null) playback.seek(targetMs);
        });

        // Lyrics Mode Anchor Header: 44dp mini cover + left-aligned title & artist + "封面" glass pill
        LinearLayout lyricsBox = column();
        LinearLayout lyricsHeader = row();
        lyricsHeader.setGravity(Gravity.CENTER_VERTICAL);
        lyricsHeader.setPadding(dp(2), dp(2), dp(2), dp(14));
        FrameLayout miniArt = artwork(9);
        miniArt.setBackground(shape(0x26000000, 9));
        playerLyricsArt = (ImageView) miniArt.getChildAt(1);
        lyricsHeader.addView(miniArt, sized(44, 44));
        LinearLayout lyricsMeta = column();
        lyricsMeta.setPadding(dp(12), 0, dp(8), 0);
        playerLyricsTitle = single("", 15.5f, pInk, true);
        lyricsMeta.addView(playerLyricsTitle, matchWrap());
        gap(lyricsMeta, 2);
        playerLyricsArtist = single("", 12.5f, pMuted, false);
        lyricsMeta.addView(playerLyricsArtist, matchWrap());
        lyricsHeader.addView(lyricsMeta, weight());
        TextView backToCover = single("封面", 11.5f, pInk, true);
        backToCover.setGravity(Gravity.CENTER);
        backToCover.setPadding(dp(12), dp(5), dp(12), dp(5));
        backToCover.setBackground(outline(pGlass, 99, pGlassStroke));
        backToCover.setOnClickListener(v -> setPlayerLyricsMode(false, true));
        lyricsHeader.addView(backToCover, sized(-2, 30));
        lyricsHeader.setOnClickListener(v -> setPlayerLyricsMode(false, true));
        lyricsBox.addView(lyricsHeader, matchWrap());
        lyricsBox.addView(playerLyricsView, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Restrained Lyrics Toolbar: ±0.5s offset adjustment + translation toggle
        LinearLayout lyricsTools = row();
        lyricsTools.setGravity(Gravity.CENTER_VERTICAL);
        lyricsTools.setPadding(dp(2), dp(8), dp(2), dp(2));

        LinearLayout offsetGroup = row();
        offsetGroup.setGravity(Gravity.CENTER_VERTICAL);
        offsetGroup.setBackground(outline(pGlass, 99, pGlassStroke));
        offsetGroup.setPadding(dp(4), dp(2), dp(4), dp(2));
        TextView minusHalf = single("-0.5s", 11.5f, pInk, true);
        minusHalf.setPadding(dp(9), dp(4), dp(9), dp(4));
        minusHalf.setOnClickListener(v -> adjustLyricsOffset(-500L));
        offsetGroup.addView(minusHalf);

        playerLyricsOffsetLabel = single("0.0s", 11.5f, pMuted, true);
        playerLyricsOffsetLabel.setPadding(dp(6), dp(4), dp(6), dp(4));
        playerLyricsOffsetLabel.setContentDescription("重置歌词时间偏移");
        playerLyricsOffsetLabel.setOnClickListener(v -> resetLyricsOffset());
        offsetGroup.addView(playerLyricsOffsetLabel);

        TextView plusHalf = single("+0.5s", 11.5f, pInk, true);
        plusHalf.setPadding(dp(9), dp(4), dp(9), dp(4));
        plusHalf.setOnClickListener(v -> adjustLyricsOffset(500L));
        offsetGroup.addView(plusHalf);
        lyricsTools.addView(offsetGroup, sized(-2, -2));

        lyricsTools.addView(new View(this), new LinearLayout.LayoutParams(0, dp(1), 1f));

        playerLyricsTransToggle = single("译", 12, pInk, true);
        playerLyricsTransToggle.setGravity(Gravity.CENTER);
        playerLyricsTransToggle.setPadding(dp(12), dp(5), dp(12), dp(5));
        playerLyricsTransToggle.setContentDescription("切换歌词翻译");
        playerLyricsTransToggle.setOnClickListener(v -> {
            lyricsShowTranslation = !lyricsShowTranslation;
            getPreferences(MODE_PRIVATE).edit().putBoolean("lyrics_show_translation", lyricsShowTranslation).apply();
            if (playerLyricsView != null) playerLyricsView.setShowTranslation(lyricsShowTranslation);
            syncLyricsToolbar();
        });
        lyricsTools.addView(playerLyricsTransToggle, sized(-2, 30));
        lyricsBox.addView(lyricsTools, matchWrap());
        syncLyricsToolbar();
        playerLyricsContainer = lyricsBox;

        // Clickable Source & Quality Pill right under Song Title & Artist (Requirement ③)
        playerSourceRibbon = row();
        playerSourceRibbon.setGravity(Gravity.CENTER_VERTICAL);
        playerSourceRibbon.setPadding(dp(10), dp(4), dp(10), dp(4));
        playerSourceRibbon.setBackground(outline(pGlass, 99, pGlassStroke));
        playerQuality = single("", 11, pInk, true);
        playerQuality.setPadding(0, 0, dp(4), 0);
        playerSourceRibbon.addView(playerQuality);
        playerSourceText = single("切换来源 ▾", 11, pInk, true);
        playerSourceRibbon.addView(playerSourceText);
        playerSourceRibbon.setContentDescription("切换音源");
        playerSourceRibbon.setOnClickListener(v -> showTrackSources());

        LinearLayout identity = row();
        identity.setGravity(Gravity.CENTER_VERTICAL);
        identity.setMinimumHeight(dp(64));
        playerIdentity = identity;
        LinearLayout songInfo = column();
        playerTitle = label("", compact ? 19 : 21, pInk, true);
        playerTitle.setMaxLines(2);
        playerTitle.setEllipsize(TextUtils.TruncateAt.END);
        songInfo.addView(playerTitle, matchWrap());
        gap(songInfo, 3);
        playerArtist = single("", 14, pMuted, false);
        playerArtist.setOnClickListener(v -> {
            if (now != null && now.track() != null && !now.track().artist().isEmpty()) {
                showArtistSheet(now.track().artist());
            }
        });
        songInfo.addView(playerArtist, matchWrap());
        gap(songInfo, 7);
        songInfo.addView(playerSourceRibbon, sized(-2, -2));
        identity.addView(songInfo, weight());
        playerFavorite = icon("heart", "收藏歌曲", pInk, () -> {
            if (now != null && now.song() != null) toggleFavorite(now.song());
        });
        playerFavorite.setGlyphSize(20);
        playerFavorite.setBackground(ripple(pGlass, 99));
        attachPressSpring(playerFavorite);
        Glyph moreBtn = icon("more", "歌曲选项", pInk, () -> {
            if (now != null && now.song() != null) songOptions(now.song(), null);
        });
        moreBtn.setGlyphSize(20);
        moreBtn.setEnabled(now.song() != null);
        moreBtn.setBackground(ripple(pGlass, 99));
        attachPressSpring(moreBtn);
        TextView lyricsBtn = single("歌词", 12, pInk, true);
        lyricsBtn.setGravity(Gravity.CENTER);
        lyricsBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        lyricsBtn.setBackground(outline(pGlass, 99, pGlassStroke));
        lyricsBtn.setContentDescription("查看歌词");
        lyricsBtn.setOnClickListener(v -> setPlayerLyricsMode(true, true));
        attachPressSpring(lyricsBtn);
        LinearLayout.LayoutParams lyrLp = sized(-2, 36);
        lyrLp.rightMargin = dp(8);
        identity.addView(lyricsBtn, lyrLp);

        LinearLayout.LayoutParams favLp = sized(42, 42);
        favLp.rightMargin = dp(8);
        identity.addView(playerFavorite, favLp);
        identity.addView(moreBtn, sized(42, 42));

        // Inline DLNA / Sonos volume strip (translucent glass)
        playerSonosInline = row();
        playerSonosInline.setGravity(Gravity.CENTER_VERTICAL);
        playerSonosInline.setPadding(dp(12), dp(6), dp(12), dp(6));
        playerSonosInline.setBackground(outline(pGlass, 14, pGlassStroke));
        playerSonosName = single("DLNA", 12, pInk, true);
        playerSonosName.setMaxWidth(dp(86));
        playerSonosInline.addView(playerSonosName);
        playerSonosVolume = new SeekBar(this);
        playerSonosVolume.setMax(100);
        playerSonosVolume.setProgressTintList(ColorStateList.valueOf(pInk));
        playerSonosVolume.setThumbTintList(ColorStateList.valueOf(pInk));
        playerSonosVolume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser && playerSonosVolumeText != null) playerSonosVolumeText.setText(value + "%");
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { volumeDragging = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                volumeDragging = false;
                if (playback != null) playback.changeVolume(bar.getProgress());
            }
        });
        LinearLayout.LayoutParams volSeekParams = new LinearLayout.LayoutParams(0, dp(32), 1);
        volSeekParams.leftMargin = dp(8);
        volSeekParams.rightMargin = dp(8);
        playerSonosInline.addView(playerSonosVolume, volSeekParams);
        playerSonosVolumeText = single("--", 12, pInk, true);
        playerSonosInline.addView(playerSonosVolumeText);
        playerSonosInline.setVisibility(View.GONE);

        if (shortScreen) {
            LinearLayout hero = row();
            FrameLayout mediaStage = new FrameLayout(this);
            playerCoverStage = coverCard;
            mediaStage.addView(coverCard, new FrameLayout.LayoutParams(-1, -1));
            mediaStage.addView(playerLyricsContainer, new FrameLayout.LayoutParams(-1, -1));
            artBounds.gravity = Gravity.CENTER_VERTICAL;
            hero.addView(mediaStage, artBounds);
            playerCover = mediaStage;
            LinearLayout rightCol = column();
            LinearLayout.LayoutParams rightBounds = weight();
            rightBounds.leftMargin = dp(20);
            rightCol.addView(identity, matchWrap());
            hero.addView(rightCol, rightBounds);
            body.addView(hero, matchWrap());
        } else {
            FrameLayout mediaStage = new FrameLayout(this);
            LinearLayout coverGroup = column();
            coverGroup.setClipChildren(false);
            coverGroup.setClipToPadding(false);
            coverGroup.setGravity(Gravity.CENTER_HORIZONTAL);
            coverGroup.addView(coverCard, artBounds);
            gap(coverGroup, 24);
            coverGroup.addView(identity, matchWrap());
            attachPlayerCoverGestures(coverGroup, false);
            playerCoverStage = coverGroup;
            int lyricsMinH = dp(Math.max(280, config.screenHeightDp - 290));
            playerLyricsContainer.setMinimumHeight(lyricsMinH);
            mediaStage.addView(coverGroup, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
            mediaStage.addView(playerLyricsContainer, new FrameLayout.LayoutParams(-1, lyricsMinH, Gravity.TOP));
            body.addView(mediaStage, matchWrap());
        }
        setPlayerLyricsMode(playerLyricsMode, false);

        LinearLayout.LayoutParams sonosLp = matchWrap();
        sonosLp.bottomMargin = dp(10);
        playerFooter.addView(playerSonosInline, sonosLp);

        // Apple Music Minimal Hairline Seek Bar (expands on drag)
        playerWaveSeek = new WaveformSeekView(this);
        playerWaveSeek.setContentDescription("播放进度");
        playerWaveSeek.setPadding(dp(2), dp(6), dp(2), dp(6));
        playerWaveSeek.setColors(pInk, 0x3DFFFFFF);
        playerWaveSeek.setOnSeekListener(new WaveformSeekView.OnSeekListener() {
            @Override public void onSeeking(long positionMs) {
                dragging = true;
                playerElapsed.setText(formatTime(positionMs));
                if (playerLyricsView != null) playerLyricsView.setPosition(positionMs);
            }
            @Override public void onSeekCommitted(long positionMs) {
                dragging = false;
                if (playerLyricsView != null) playerLyricsView.setPosition(positionMs);
                if (playback != null) playback.seek(positionMs);
            }
        });
        playerFooter.addView(playerWaveSeek, sized(-1, shortScreen ? 24 : 28));
        LinearLayout times = row();
        times.setGravity(Gravity.CENTER_VERTICAL);
        times.setPadding(dp(2), 0, dp(2), 0);
        playerElapsed = label("", 11.5f, pSubtle, false);
        playerDuration = label("", 11.5f, pSubtle, false);
        times.addView(playerElapsed);
        times.addView(new View(this), new LinearLayout.LayoutParams(0, dp(1), 1));
        times.addView(playerDuration);
        playerFooter.addView(times, matchWrap());

        playerMode = icon("repeat", "切换播放方式", pMuted, this::cycleMode);
        Glyph queueButton = icon("player-queue", "播放队列", pMuted, this::showQueue);
        gap(playerFooter, shortScreen ? 6 : 14 + Math.min(18, tallSpace / 8));
        LinearLayout controls = row();
        controls.setGravity(Gravity.CENTER);
        playerPrevious = icon("previous", "上一首", pInk, () -> { if (playback != null) playback.step(-1); });
        playerPlay = icon("play", "播放", 0xFF14161A, () -> {
            if (playback != null) {
                keepService();
                playback.toggle();
            }
        });
        playerPlay.setGlyphSize(28);
        playerNext = icon("next", "下一首", pInk, () -> { if (playback != null) playback.step(1); });
        playerPrevious.setGlyphSize(26);
        playerNext.setGlyphSize(26);
        playerPlay.setBackground(ripple(pInk, 99));
        attachPressSpring(playerPlay);
        attachPressSpring(playerPrevious);
        attachPressSpring(playerNext);
        controls.setClipChildren(false);
        controls.setClipToPadding(false);
        int playSize = compact ? 58 : 64;
        transportSlot(controls, playerMode);
        transportSlot(controls, playerPrevious);
        controls.addView(playerPlay, sized(playSize, playSize));
        transportSlot(controls, playerNext);
        transportSlot(controls, queueButton);
        playerFooter.addView(controls, matchWrap());
        playerMessage = label("", 11.5f, pMuted, true);
        playerMessage.setGravity(Gravity.CENTER);
        playerMessage.setMinHeight(dp(20));
        playerMessage.setPadding(dp(12), dp(3), dp(12), dp(3));
        playerMessage.setOnClickListener(view -> {
            if (now != null && now.state() == PlaybackState.STATE_ERROR) showTrackSources();
        });
        LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(-2, -2);
        msgLp.gravity = Gravity.CENTER_HORIZONTAL;
        msgLp.bottomMargin = dp(4);
        playerFooter.addView(playerMessage, 0, msgLp);
        updatePlayer();
    }

    private void attachPlayerCoverGestures(View target, boolean allowHorizontalSkipAndTap) {
        final float[] down = new float[2];
        final int[] mode = {0}; // 0: undecided, 1: horizontal skip, 2: vertical pull-down
        final int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        target.setOnTouchListener((v, ev) -> {
            if (page != Page.PLAYER || playerLyricsMode) return false;
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN -> {
                    down[0] = ev.getRawX();
                    down[1] = ev.getRawY();
                    mode[0] = 0;
                    return allowHorizontalSkipAndTap;
                }
                case android.view.MotionEvent.ACTION_MOVE -> {
                    float dx = ev.getRawX() - down[0];
                    float dy = ev.getRawY() - down[1];
                    if (mode[0] == 0) {
                        if (allowHorizontalSkipAndTap && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                            mode[0] = 1;
                            if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                        } else if (dy > slop && dy > Math.abs(dx) * 1.15f) {
                            mode[0] = 2;
                            if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                        }
                    }
                    if (mode[0] == 1) {
                        v.setTranslationX(dx * 0.45f);
                        v.setRotation(Math.max(-4f, Math.min(4f, dx / dp(72))));
                        return true;
                    }
                    if (mode[0] == 2 && overlayLayout != null) {
                        overlayLayout.setTranslationY(Math.max(0f, dy * 0.65f));
                        return true;
                    }
                    return false;
                }
                case android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                    boolean isUp = ev.getActionMasked() == android.view.MotionEvent.ACTION_UP;
                    float dx = ev.getRawX() - down[0];
                    float dy = ev.getRawY() - down[1];
                    if (mode[0] == 1) {
                        v.animate().translationX(0f).rotation(0f).setDuration(200L).start();
                        if (isUp && playback != null) {
                            if (dx < -dp(64)) {
                                coverSwipeDir = 1;
                                playback.step(1);
                            } else if (dx > dp(64)) {
                                coverSwipeDir = -1;
                                playback.step(-1);
                            }
                        }
                        mode[0] = 0;
                        return true;
                    }
                    if (mode[0] == 2 && overlayLayout != null) {
                        if (isUp && dy > dp(72)) {
                            dismissPlayerSmoothly();
                        } else {
                            overlayLayout.animate().translationY(0f).setDuration(180L).start();
                        }
                        mode[0] = 0;
                        return true;
                    }
                    if (isUp && allowHorizontalSkipAndTap && Math.hypot(dx, dy) < slop) {
                        setPlayerLyricsMode(true, true);
                        return true;
                    }
                    mode[0] = 0;
                    return false;
                }
                default -> { return false; }
            }
        });
    }

    private void showEqualizerSheet() {
        EqualizerEngine eq = playback == null ? null : playback.equalizer();
        if (eq == null) {
            Toast.makeText(this, "播放服务尚未就绪", Toast.LENGTH_SHORT).show();
            return;
        }
        showSheet("音效与均衡器 (EQ)", (dialog, content) -> {
            Runnable[] rebind = new Runnable[1];
            LinearLayout holder = column();
            content.addView(holder, matchWrap());

            rebind[0] = () -> {
                holder.removeAllViews();
                boolean on = eq.isEnabled();
                LinearLayout topRow = row();
                topRow.setGravity(Gravity.CENTER_VERTICAL);
                topRow.addView(label(on ? "均衡器已开启 · " + eq.preset().label : "均衡器已关闭（原声直出）", 14, ink, true), weight());
                TextView toggle = single(on ? "已开启" : "已关闭", 12, on ? onAccent : muted, true);
                toggle.setPadding(dp(14), dp(6), dp(14), dp(6));
                toggle.setBackground(on ? shape(accent, 99) : outline(surface, 99, line));
                toggle.setOnClickListener(v -> {
                    eq.setEnabled(!on);
                    if (page == Page.APPEARANCE) render();
                    rebind[0].run();
                });
                topRow.addView(toggle, sized(-2, -2));
                holder.addView(topRow, matchWrap());
                gap(holder, 14);

                // 6 Presets wrap row
                FlowWrapLayout presetWrap = new FlowWrapLayout(this, dp(8), dp(8));
                for (EqualizerEngine.Preset p : EqualizerEngine.Preset.values()) {
                    boolean active = eq.isEnabled() && eq.preset() == p;
                    TextView chip = single(p.label, 12.5f, active ? onAccent : ink, active);
                    chip.setPadding(dp(13), dp(6), dp(13), dp(6));
                    chip.setBackground(active ? shape(accent, 99) : outline(theme.inputBg, 99, line));
                    chip.setOnClickListener(v -> {
                        eq.selectPreset(p);
                        if (page == Page.APPEARANCE) render();
                        rebind[0].run();
                    });
                    presetWrap.addView(chip);
                }
                holder.addView(presetWrap, matchWrap());
                gap(holder, 14);

                // 5-band SeekBars (-12dB .. +12dB)
                short[] levels = eq.bandLevels();
                for (int b = 0; b < EqualizerEngine.BAND_COUNT; b++) {
                    final int bandIdx = b;
                    LinearLayout bandRow = row();
                    bandRow.setGravity(Gravity.CENTER_VERTICAL);
                    bandRow.addView(single(EqualizerEngine.BAND_LABELS[b], 12, muted, true), sized(54, -2));
                    TextView dbVal = single(String.format(Locale.ROOT, "%+.1fdB", levels[b] / 100.0), 11.5f, ink, false);
                    dbVal.setGravity(Gravity.END);
                    SeekBar bar = new SeekBar(this);
                    bar.setMax(EqualizerEngine.MAX_MB - EqualizerEngine.MIN_MB);
                    bar.setProgress(levels[b] - EqualizerEngine.MIN_MB);
                    bar.setProgressTintList(ColorStateList.valueOf(accent));
                    bar.setThumbTintList(ColorStateList.valueOf(accent));
                    bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                        @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                            if (fromUser) {
                                short mb = (short) (progress + EqualizerEngine.MIN_MB);
                                dbVal.setText(String.format(Locale.ROOT, "%+.1fdB", mb / 100.0));
                                eq.setBandLevel(bandIdx, mb);
                            }
                        }
                        @Override public void onStartTrackingTouch(SeekBar s) {}
                        @Override public void onStopTrackingTouch(SeekBar s) {
                            if (page == Page.APPEARANCE) render();
                            rebind[0].run();
                        }
                    });
                    bandRow.addView(bar, new LinearLayout.LayoutParams(0, dp(32), 1f));
                    bandRow.addView(dbVal, sized(54, -2));
                    holder.addView(bandRow, matchWrap());
                    gap(holder, 4);
                }

                // BassBoost slider
                gap(holder, 6);
                LinearLayout bassRow = row();
                bassRow.setGravity(Gravity.CENTER_VERTICAL);
                bassRow.addView(single("低音增强", 12.5f, ink, true), sized(60, -2));
                TextView bassVal = single((eq.bassStrength() / 10) + "%", 11.5f, accent, true);
                bassVal.setGravity(Gravity.END);
                SeekBar bassBar = new SeekBar(this);
                bassBar.setMax(1000);
                bassBar.setProgress(eq.bassStrength());
                bassBar.setProgressTintList(ColorStateList.valueOf(accent));
                bassBar.setThumbTintList(ColorStateList.valueOf(accent));
                bassBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                        if (fromUser) {
                            bassVal.setText((progress / 10) + "%");
                            eq.setBassStrength((short) progress);
                        }
                    }
                    @Override public void onStartTrackingTouch(SeekBar s) {}
                    @Override public void onStopTrackingTouch(SeekBar s) {
                        if (page == Page.APPEARANCE) render();
                        rebind[0].run();
                    }
                });
                bassRow.addView(bassBar, new LinearLayout.LayoutParams(0, dp(32), 1f));
                bassRow.addView(bassVal, sized(48, -2));
                holder.addView(bassRow, matchWrap());
            };
            rebind[0].run();
        });
    }

    private void renderPlayerHeader() {
        header.removeAllViews();
        final int pInk = 0xF5FFFFFF;
        final int pMuted = 0xCCFFFFFF;
        final int pGlass = 0x24FFFFFF;
        final int pGlassStroke = 0x36FFFFFF;

        // Top Apple Music Grabber Pill
        View grabber = new View(this);
        grabber.setBackground(shape(0x58FFFFFF, 99));
        FrameLayout.LayoutParams grabLp = new FrameLayout.LayoutParams(dp(36), dp(4),
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        grabLp.topMargin = dp(4);
        header.addView(grabber, grabLp);

        // Pull-down gesture on player header to smoothly dismiss fullscreen player
        final float[] dragStartY = {0f};
        header.setOnTouchListener((v, ev) -> {
            if (page != Page.PLAYER) return false;
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN -> {
                    dragStartY[0] = ev.getRawY();
                    return false;
                }
                case android.view.MotionEvent.ACTION_MOVE -> {
                    float dy = ev.getRawY() - dragStartY[0];
                    if (dy > dp(10) && overlayLayout != null) {
                        overlayLayout.setTranslationY(dy * 0.65f);
                        return true;
                    }
                    return false;
                }
                case android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    float dy = ev.getRawY() - dragStartY[0];
                    if (overlayLayout != null && overlayLayout.getTranslationY() > 0f) {
                        if (ev.getActionMasked() == android.view.MotionEvent.ACTION_UP && dy > dp(64)) {
                            dismissPlayerSmoothly();
                        } else {
                            overlayLayout.animate().translationY(0f).setDuration(180L).start();
                        }
                        return true;
                    }
                    return false;
                }
                default -> { return false; }
            }
        });

        FrameLayout.LayoutParams backBounds = new FrameLayout.LayoutParams(dp(44), dp(44),
                Gravity.START | Gravity.CENTER_VERTICAL);
        backBounds.setMarginStart(dp(14));
        header.addView(icon("chevron-down", "收起播放器", pInk, this::onBackPressed), backBounds);

        playerOutputPill = buildOutputPill(true);
        playerOutputPillDot = playerOutputPill.getChildAt(0);
        playerOutputPillLabel = (TextView) playerOutputPill.getChildAt(1);
        syncOutputPill(playerOutputPill, playerOutputPillDot, playerOutputPillLabel, true);
        FrameLayout.LayoutParams centerBounds = new FrameLayout.LayoutParams(-2, dp(32), Gravity.CENTER);
        header.addView(playerOutputPill, centerBounds);

        playerSleepPill = single("定时", 11.5f, pMuted, true);
        playerSleepPill.setGravity(Gravity.CENTER);
        playerSleepPill.setPadding(dp(11), dp(5), dp(11), dp(5));
        playerSleepPill.setBackground(outline(pGlass, 99, pGlassStroke));
        playerSleepPill.setOnClickListener(v -> showSleepTimerSheet());
        syncSleepPill();
        playerCast = null;
        FrameLayout.LayoutParams srcBounds = new FrameLayout.LayoutParams(-2, dp(30),
                Gravity.END | Gravity.CENTER_VERTICAL);
        srcBounds.setMarginEnd(dp(18));
        header.addView(playerSleepPill, srcBounds);
    }

    private HorizontalScrollView edgeScroll() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setClipToPadding(false);
        hsv.setPadding(dp(18), 0, dp(18), 0);
        return hsv;
    }

    private void addEdgeScroll(HorizontalScrollView hsv) {
        LinearLayout.LayoutParams lp = matchWrap();
        lp.leftMargin = -dp(18);
        lp.rightMargin = -dp(18);
        body.addView(hsv, lp);
    }

    private static String compactQualityLabel(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String t = raw.trim();
        if (t.startsWith("FLAC")) {
            if (t.contains("24")) return "FLAC 24bit";
            return "FLAC";
        }
        if (t.contains("320")) return "320k";
        if (t.contains("192")) return "192k";
        if (t.contains("128")) return "128k";
        return t.replace("MP3 · ", "").replace(" kbps", "k").trim();
    }

    private static String platformIcon(String platform) {
        if (platform == null) return "note";
        if (platform.contains("网易")) return "plat-netease";
        if (platform.contains("QQ") || platform.contains("qq")) return "plat-qq";
        if (platform.contains("酷我")) return "plat-kuwo";
        if (platform.contains("酷狗")) return "plat-kugou";
        return "note";
    }

    private void showSourcePreferencesSheet() {
        showSheet("来源管理", (dialog, content) -> {
            content.addView(label("调整平台开关与优先级顺序（排在前面的平台优先作为默认播放源）", 12.5f, muted, false), matchWrap());
            gap(content, 12);
            LinearLayout listHolder = column();
            content.addView(listHolder, matchWrap());
            final Runnable[] refreshRef = new Runnable[1];
            refreshRef[0] = () -> {
                listHolder.removeAllViews();
                List<String> ordered = SourcePreferences.orderedPlatforms(this);
                for (int i = 0; i < ordered.size(); i++) {
                    final String platform = ordered.get(i);
                    final boolean enabled = SourcePreferences.isEnabled(this, platform);
                    LinearLayout item = row();
                    item.setGravity(Gravity.CENTER_VERTICAL);
                    item.setPadding(dp(12), dp(10), dp(10), dp(10));
                    item.setBackground(shape(panelMuted, 14));

                    TextView rankView = single(String.valueOf(i + 1), 13, enabled ? accent : muted, true);
                    rankView.setGravity(Gravity.CENTER);
                    item.addView(rankView, sized(20, 24));

                    Glyph pIcon = new Glyph(platformIcon(platform), enabled ? ink : muted);
                    pIcon.setGlyphSize(18);
                    LinearLayout.LayoutParams piLp = sized(26, 26);
                    piLp.leftMargin = dp(4);
                    item.addView(pIcon, piLp);

                    LinearLayout meta = column();
                    meta.setPadding(dp(8), 0, dp(8), 0);
                    meta.addView(single(SourcePreferences.shortName(platform), 15, enabled ? ink : muted, true));
                    meta.addView(single(enabled ? "已启用" : "已关闭", 11.5f, muted, false));
                    item.addView(meta, weight());

                    if (i > 0) {
                        Glyph up = icon("chevron-up", "上移", muted, () -> {
                            SourcePreferences.move(this, platform, -1);
                            if (page == Page.APPEARANCE) render();
                            refreshRef[0].run();
                        });
                        up.setGlyphSize(16);
                        item.addView(up, sized(32, 34));
                    }
                    if (i + 1 < ordered.size()) {
                        Glyph down = icon("chevron-down", "下移", muted, () -> {
                            SourcePreferences.move(this, platform, 1);
                            if (page == Page.APPEARANCE) render();
                            refreshRef[0].run();
                        });
                        down.setGlyphSize(16);
                        item.addView(down, sized(32, 34));
                    }
                    TextView toggle = single(enabled ? "开启" : "关闭", 12, enabled ? onAccent : muted, true);
                    toggle.setGravity(Gravity.CENTER);
                    toggle.setPadding(dp(12), dp(6), dp(12), dp(6));
                    toggle.setBackground(shape(enabled ? accent : surface, 99));
                    toggle.setOnClickListener(v -> {
                        if (!SourcePreferences.setEnabled(this, platform, !enabled)) {
                            Toast.makeText(this, "至少保留一个启用的音乐平台", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (page == Page.APPEARANCE) render();
                        refreshRef[0].run();
                    });
                    LinearLayout.LayoutParams tLp = sized(-2, -2);
                    tLp.leftMargin = dp(6);
                    item.addView(toggle, tLp);

                    listHolder.addView(item, matchWrap());
                    gap(listHolder, 8);
                }
            };
            refreshRef[0].run();
            gap(content, 8);
            content.addView(sheetRow("wave", "默认音质设置", QualityPreferences.summary(this), false, () -> {
                dialog.dismiss();
                showQualitySettingsSheet();
            }), matchWrap());
        });
    }

    private List<String> songPlatformNames(Catalog.Song song) {
        List<String> names = new ArrayList<>();
        if (song == null) return names;
        for (Catalog.Track t : song.tracks()) {
            String shortName = SourcePreferences.shortName(t.source());
            if (!shortName.isEmpty() && !names.contains(shortName)) names.add(shortName);
        }
        return names;
    }

    private boolean hasLosslessVariant(Catalog.Song song) {
        if (song == null) return false;
        for (Catalog.Track t : song.tracks()) {
            if ("audio/flac".equals(t.type()) || "audio/alac".equals(t.type()) || "audio/wav".equals(t.type())) {
                return true;
            }
        }
        return false;
    }

    private TextView rowTag(String text, int color, int bgColor) {
        TextView tag = single(text, 10, color, true);
        tag.setPadding(dp(5), dp(1), dp(5), dp(1));
        tag.setBackground(shape(bgColor, 4));
        LinearLayout.LayoutParams lp = sized(-2, -2);
        lp.rightMargin = dp(5);
        tag.setLayoutParams(lp);
        return tag;
    }

    private void rememberPreferredSource(Catalog.Song song, Catalog.Track preferred) {
        if (song == null || preferred == null) return;
        int favIdx = favoriteIndex(song);
        if (favIdx >= 0) {
            Catalog.Song saved = favorites.get(favIdx);
            List<Catalog.Track> merged = new ArrayList<>();
            merged.add(preferred);
            for (Catalog.Track t : saved.tracks()) {
                if (!t.audio().equals(preferred.audio())) merged.add(t);
            }
            favorites.set(favIdx, new Catalog.Song(merged));
            saveFavorites();
        }
        if (library != null) library.updatePreferredSource(song, preferred);
    }

    private void showTrackSources() {
        if (now == null || now.song() == null) return;
        showTrackSources(now.song(), true);
    }

    private void showTrackSources(Catalog.Song song, boolean playingCurrent) {
        if (song == null || playback == null) return;
        Catalog.Track current = playingCurrent && now != null ? now.track() : song.first();
        List<Catalog.Track> candidates = new ArrayList<>(song.tracks());
        List<String> existingPlatforms = new ArrayList<>();
        for (Catalog.Track t : candidates) existingPlatforms.add(t.source());
        List<String> missingPlatforms = new ArrayList<>();
        for (String p : SourcePreferences.enabledPlatforms(this)) {
            if (!existingPlatforms.contains(p)) missingPlatforms.add(p);
        }

        String title = playingCurrent ? "切换音源（保持当前进度与队列）" : "选择音源 · " + song.first().title();
        showSheet(title, (dialog, content) -> {
            if (playingCurrent && !playback.audioSpec().isEmpty()) {
                TextView specBadge = single("当前真实规格：" + playback.audioSpec(), 12.5f, accent, true);
                specBadge.setPadding(dp(12), dp(7), dp(12), dp(7));
                specBadge.setBackground(shape(soft, 10));
                content.addView(specBadge, matchWrap());
                gap(content, 10);
            }
            LinearLayout listHolder = column();
            java.util.function.Consumer<Catalog.Track> appendCandidate = candidate -> {
                boolean selected = current != null && candidate.audio().equals(current.audio());
                String dur = candidate.duration() > 0 ? formatTime(candidate.duration()) : "--:--";
                String status = candidate.blocksDirectPlayback() ? "VIP/受限"
                        : (candidate.restricted() ? "试听/VIP" : "可播放");
                String qualityHint = ("audio/flac".equals(candidate.type()) ? "无损 FLAC" : "320k / 标准");
                String sub = dur + " · " + qualityHint + " · " + status;
                listHolder.addView(sheetRow(platformIcon(candidate.source()), SourcePreferences.shortName(candidate.source()), sub, selected, () -> {
                    dialog.dismiss();
                    keepService();
                    rememberPreferredSource(song, candidate);
                    if (playingCurrent) {
                        playback.chooseSource(candidate);
                        Toast.makeText(this, "已切换至 " + SourcePreferences.shortName(candidate.source()), Toast.LENGTH_SHORT).show();
                    } else {
                        List<Catalog.Track> reordered = new ArrayList<>();
                        reordered.add(candidate);
                        for (Catalog.Track t : candidates) {
                            if (!t.audio().equals(candidate.audio())) reordered.add(t);
                        }
                        play(Collections.singletonList(new Catalog.Song(reordered)), 0, PlaybackOrder.Mode.SEQUENTIAL);
                    }
                }), matchWrap());
            };
            for (Catalog.Track candidate : candidates) appendCandidate.accept(candidate);
            content.addView(listHolder, matchWrap());

            if (!missingPlatforms.isEmpty() && current != null && !current.title().isEmpty()) {
                TextView probing = label("正在查找其他平台同名版本…", 12.5f, muted, false);
                probing.setPadding(dp(4), dp(8), dp(4), dp(4));
                content.addView(probing, matchWrap());
                String q = (current.title() + " " + current.artist()).trim();
                java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger(missingPlatforms.size());
                for (String plat : missingPlatforms) {
                    providers.execute(() -> {
                        Catalog.Track matched = null;
                        try {
                            var found = ChineseSources.search(plat, q, 1);
                            for (Catalog.Track item : found.items()) {
                                if (Catalog.sameRecording(current, item)) {
                                    matched = item;
                                    break;
                                }
                            }
                        } catch (Exception ignored) {}
                        final Catalog.Track foundTrack = matched;
                        boolean finished = left.decrementAndGet() == 0;
                        runOnUiThread(() -> {
                            if (isDestroyed() || !dialog.isShowing()) return;
                            if (foundTrack != null && candidates.stream().noneMatch(t -> t.audio().equals(foundTrack.audio()))) {
                                candidates.add(foundTrack);
                                appendCandidate.accept(foundTrack);
                            }
                            if (finished) probing.setVisibility(View.GONE);
                        });
                    });
                }
            }
            gap(content, 8);
            content.addView(sheetRow("gear", "来源管理与优先级", "调整平台开关、优先级与默认音质", false, () -> {
                dialog.dismiss();
                showSourcePreferencesSheet();
            }), matchWrap());
        });
    }

    private void showSleepTimerSheet() {
        if (playback == null) return;
        long rem = playback.sleepRemainingMs();
        boolean afterCurrent = playback.sleepAfterCurrent();
        showSheet("定时关闭", (dialog, content) -> {
            if (rem > 0) {
                long mins = Math.max(1L, (rem + 59_999L) / 60_000L);
                content.addView(label("当前定时：剩余约 " + mins + " 分钟", 13, accent, true), matchWrap());
                gap(content, 8);
            } else if (afterCurrent) {
                content.addView(label("当前定时：播完本曲后自动停止", 13, accent, true), matchWrap());
                gap(content, 8);
            }
            for (int mins : new int[]{15, 30, 60}) {
                content.addView(sheetRow("clock-" + mins, mins + " 分钟后停止", "", false, () -> {
                    playback.setSleepTimerMinutes(mins);
                    syncSleepPill();
                    Toast.makeText(this, "已设置 " + mins + " 分钟后停止播放", Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                }), matchWrap());
            }
            content.addView(sheetRow("note", "播完当前歌曲后停止", "", afterCurrent, () -> {
                playback.setSleepAfterCurrentTrack();
                syncSleepPill();
                Toast.makeText(this, "将在本曲播完后停止播放", Toast.LENGTH_SHORT).show();
                dialog.dismiss();
            }), matchWrap());
            if (rem > 0 || afterCurrent) {
                gap(content, 6);
                content.addView(sheetRow("close", "关闭定时", "", false, () -> {
                    playback.cancelSleepTimer();
                    syncSleepPill();
                    Toast.makeText(this, "已关闭定时停止", Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                }), matchWrap());
            }
        });
    }

    private void syncSleepPill() {
        if (playerSleepPill == null || playback == null) return;
        long rem = playback.sleepRemainingMs();
        boolean active = playback.sleepAfterCurrent() || rem > 0;
        if (playback.sleepAfterCurrent()) {
            setTextIfChanged(playerSleepPill, "本曲后停");
            playerSleepPill.setTextColor(onAccent);
            playerSleepPill.setBackground(shape(accent, 99));
            hudHandler.removeCallbacks(sleepCountdownTick);
        } else if (rem > 0) {
            long totalSec = (rem + 999L) / 1_000L;
            long mm = totalSec / 60L;
            long ss = totalSec % 60L;
            setTextIfChanged(playerSleepPill, String.format(Locale.ROOT, "%02d:%02d", mm, ss));
            playerSleepPill.setTextColor(onAccent);
            playerSleepPill.setBackground(shape(accent, 99));
            hudHandler.removeCallbacks(sleepCountdownTick);
            hudHandler.postDelayed(sleepCountdownTick, 1_000L);
        } else {
            setTextIfChanged(playerSleepPill, "定时");
            boolean onPlayer = page == Page.PLAYER;
            playerSleepPill.setTextColor(onPlayer ? 0xCCFFFFFF : muted);
            playerSleepPill.setBackground(onPlayer ? outline(0x24FFFFFF, 99, 0x36FFFFFF) : outline(surface, 99, line));
            hudHandler.removeCallbacks(sleepCountdownTick);
        }
        if (active) {
            if (sleepPulseAnimator == null || sleepPulseAnimator.getTarget() != playerSleepPill) {
                if (sleepPulseAnimator != null) sleepPulseAnimator.cancel();
                sleepPulseAnimator = android.animation.ObjectAnimator.ofFloat(playerSleepPill, View.ALPHA, 1f, 0.65f);
                sleepPulseAnimator.setDuration(900L);
                sleepPulseAnimator.setRepeatMode(android.animation.ValueAnimator.REVERSE);
                sleepPulseAnimator.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                sleepPulseAnimator.start();
            } else if (!sleepPulseAnimator.isRunning()) {
                sleepPulseAnimator.start();
            }
        } else {
            if (sleepPulseAnimator != null) {
                sleepPulseAnimator.cancel();
                sleepPulseAnimator = null;
            }
            playerSleepPill.setAlpha(1f);
        }
    }

    private long savedLyricsOffset(String key) {
        if (key == null || key.isEmpty()) return 0L;
        return getSharedPreferences("lyrics_offset", MODE_PRIVATE).getLong(key, 0L);
    }

    private void adjustLyricsOffset(long deltaMs) {
        if (lyricsTrackKey == null || lyricsTrackKey.isEmpty() || playerLyricsView == null) return;
        long next = Math.max(-15_000L, Math.min(15_000L, savedLyricsOffset(lyricsTrackKey) + deltaMs));
        getSharedPreferences("lyrics_offset", MODE_PRIVATE).edit().putLong(lyricsTrackKey, next).apply();
        playerLyricsView.setOffsetMs(next);
        syncLyricsToolbar();
    }

    private void resetLyricsOffset() {
        if (lyricsTrackKey == null || lyricsTrackKey.isEmpty() || playerLyricsView == null) return;
        getSharedPreferences("lyrics_offset", MODE_PRIVATE).edit().remove(lyricsTrackKey).apply();
        playerLyricsView.setOffsetMs(0L);
        syncLyricsToolbar();
    }

    private void syncLyricsToolbar() {
        if (playerLyricsOffsetLabel != null) {
            long off = savedLyricsOffset(lyricsTrackKey);
            String label = off == 0L ? "0.0s" : String.format(Locale.ROOT, "%+.1fs", off / 1000.0);
            setTextIfChanged(playerLyricsOffsetLabel, label);
            playerLyricsOffsetLabel.setTextColor(off == 0L ? 0xB8FFFFFF : 0xFFFFFFFF);
        }
        if (playerLyricsTransToggle != null) {
            boolean hasTrans = playerLyricsView != null && playerLyricsView.hasTranslation();
            playerLyricsTransToggle.setVisibility(hasTrans ? View.VISIBLE : View.GONE);
            playerLyricsTransToggle.setTextColor(lyricsShowTranslation ? 0xFFFFFFFF : 0x99FFFFFF);
            playerLyricsTransToggle.setBackground(lyricsShowTranslation
                    ? shape(accent, 99) : outline(0x24FFFFFF, 99, 0x36FFFFFF));
        }
    }

    private void showRecentHistorySheet() {
        List<Catalog.Song> recent = playback == null || playback.history() == null
                ? Collections.emptyList() : playback.history().all();
        showSheet("最近播放（" + recent.size() + "）", (dialog, content) -> {
            if (recent.isEmpty()) {
                content.addView(label("还没有播放记录，去发现页听几首歌吧。", 14, muted, false), matchWrap());
                return;
            }
            LinearLayout topActions = row();
            TextView playAll = pill("播放全部", () -> {
                dialog.dismiss();
                play(recent, 0, PlaybackOrder.Mode.SEQUENTIAL);
            });
            playAll.setTextColor(onAccent);
            playAll.setBackground(ripple(accent, 12));
            topActions.addView(playAll, new LinearLayout.LayoutParams(0, dp(42), 1));
            topActions.addView(new View(this), sized(10, 1));
            TextView clearBtn = pill("清空记录", () -> {
                if (playback != null && playback.history() != null) playback.history().clear();
                dialog.dismiss();
                render();
                Toast.makeText(this, "已清空最近播放", Toast.LENGTH_SHORT).show();
            });
            clearBtn.setTextColor(muted);
            clearBtn.setBackground(outline(surface, 12, line));
            topActions.addView(clearBtn, new LinearLayout.LayoutParams(0, dp(42), 1));
            content.addView(topActions, matchWrap());
            gap(content, 10);
            int limit = Math.min(recent.size(), 50);
            for (int i = 0; i < limit; i++) {
                final int idx = i;
                Catalog.Track t = recent.get(i).first();
                content.addView(sheetRow("note", t.title(), t.artist() + " · " + t.source(), false, () -> {
                    dialog.dismiss();
                    play(recent, idx, PlaybackOrder.Mode.SEQUENTIAL);
                }), matchWrap());
            }
        });
    }

    private void showImportPlaylistSheet() {
        showSheet("外部歌单链接导入", (dialog, content) -> {
            content.addView(label("支持粘贴网易云、QQ 音乐或酷我歌单分享链接（含短链）", 13, muted, false), matchWrap());
            gap(content, 10);
            LinearLayout fieldRow = row();
            EditText input = sourceField("粘贴歌单链接或分享文案…", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            fieldRow.addView(input, new LinearLayout.LayoutParams(0, dp(48), 1));
            TextView paste = pill("粘贴", () -> pastePlaylistLink(input));
            paste.setTextColor(accent);
            paste.setBackground(ripple(soft, 12));
            LinearLayout.LayoutParams pasteLp = sized(58, 48);
            pasteLp.leftMargin = dp(8);
            fieldRow.addView(paste, pasteLp);
            content.addView(fieldRow, matchWrap());
            gap(content, 10);
            TextView status = label("", 13, muted, false);
            status.setVisibility(View.GONE);
            content.addView(status, matchWrap());
            gap(content, 12);
            TextView submit = pill("解析并导入为本地歌单", null);
            submit.setTextColor(onAccent);
            submit.setBackground(ripple(accent, 12));
            submit.setOnClickListener(v -> {
                String raw = input.getText().toString().trim();
                if (raw.isEmpty()) {
                    input.setError("请先粘贴歌单链接");
                    return;
                }
                submit.setEnabled(false);
                status.setText("正在解析歌单曲目…");
                status.setVisibility(View.VISIBLE);
                tasks.execute(() -> {
                    try {
                        RemotePlaylists.ImportedPlaylist imported = RemotePlaylists.importByLink(raw);
                        runOnUiThread(() -> {
                            if (isDestroyed() || isFinishing()) return;
                            PlaylistLibrary.Playlist created = library.create(imported.title());
                            int added = 0;
                            for (Catalog.Song s : imported.songs()) {
                                if (library.add(created, s)) added++;
                            }
                            dialog.dismiss();
                            activeList = created;
                            pageScroll.scrollTo(0, 0);
                            render();
                            Toast.makeText(this, "已导入「" + created.name() + "」（" + added + " 首）", Toast.LENGTH_LONG).show();
                        });
                    } catch (Throwable err) {
                        runOnUiThread(() -> {
                            if (isDestroyed() || isFinishing()) return;
                            submit.setEnabled(true);
                            String msg = err.getMessage();
                            status.setText(msg == null || msg.isEmpty() ? "歌单解析失败" : msg);
                            status.setTextColor(dangerColor);
                        });
                    }
                });
            });
            content.addView(submit, sized(-1, 48));
        });
    }

    private void showArtistSheet(String artistName) {
        if (artistName == null || artistName.trim().isEmpty()) return;
        String primaryArtist = artistName.split("[/、,;&]+")[0].trim();
        if (primaryArtist.isEmpty()) primaryArtist = artistName.trim();
        final String artistQuery = primaryArtist;
        showSheet("歌手 · " + artistQuery, (dialog, content) -> {
            TextView status = label("正在聚合全网热门单曲…", 13, muted, false);
            content.addView(status, matchWrap());
            tasks.execute(() -> {
                List<Catalog.Song> results = new ArrayList<>();
                try {
                    List<Catalog.Track> merged = new ArrayList<>();
                    for (String platform : new String[]{ChineseSources.NETEASE, ChineseSources.QQ, ChineseSources.KUWO}) {
                        try {
                            Catalog.Page<Catalog.Track> p = ChineseSources.search(platform, artistQuery, 1);
                            if (p != null) {
                                for (Catalog.Track t : p.items()) {
                                    if (t.artist().toLowerCase(Locale.ROOT).contains(artistQuery.toLowerCase(Locale.ROOT))) {
                                        merged.add(t);
                                    }
                                }
                            }
                        } catch (Exception ignored) {}
                    }
                    for (Catalog.Track t : merged) {
                        Catalog.Song candidate = new Catalog.Song(Collections.singletonList(t));
                        boolean exists = false;
                        for (Catalog.Song existing : results) {
                            if (Catalog.sameSong(existing, candidate)) { exists = true; break; }
                        }
                        if (!exists) results.add(candidate);
                    }
                } catch (Exception ignored) {}
                List<Catalog.Song> found = results;
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    content.removeAllViews();
                    if (found.isEmpty()) {
                        content.addView(label("暂未找到「" + artistQuery + "」的更多单曲", 14, muted, false), matchWrap());
                        return;
                    }
                    TextView playAll = pill("播放全部（" + found.size() + " 首）", () -> {
                        dialog.dismiss();
                        play(found, 0, PlaybackOrder.Mode.SEQUENTIAL);
                    });
                    playAll.setTextColor(onAccent);
                    playAll.setBackground(ripple(accent, 12));
                    content.addView(playAll, sized(-1, 44));
                    gap(content, 10);
                    int limit = Math.min(found.size(), 40);
                    for (int i = 0; i < limit; i++) {
                        final int idx = i;
                        Catalog.Track t = found.get(i).first();
                        content.addView(sheetRow("note", t.title(), t.artist() + " · " + t.source(), false, () -> {
                            dialog.dismiss();
                            play(found, idx, PlaybackOrder.Mode.SEQUENTIAL);
                        }), matchWrap());
                    }
                });
            });
        });
    }

    private void transportSlot(LinearLayout controls, Glyph control) {
        FrameLayout slot = new FrameLayout(this);
        slot.addView(control, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
        controls.addView(slot, new LinearLayout.LayoutParams(0, dp(48), 1));
    }

    private void positionPlayerBackdrop() {
        if (playerCover == null || playerBackdrop == null || playerCover.getWidth() <= 0) return;
        int[] origin = new int[2];
        int[] cover = new int[2];
        root.getLocationInWindow(origin);
        playerCover.getLocationInWindow(cover);
        int size = playerCover.getWidth();
        playerBackdrop.setCoverPosition(cover[0] - origin[0] + size / 2, cover[1] - origin[1] + size / 2, size);
    }

    private void setPlayerLyricsMode(boolean lyricsMode, boolean animate) {
        playerLyricsMode = lyricsMode;
        if (playerCoverStage == null || playerLyricsContainer == null) return;
        if (playerIdentity != null && playerIdentity.getParent() != playerCoverStage) {
            playerIdentity.setVisibility(lyricsMode ? View.INVISIBLE : View.VISIBLE);
        }
        if (!animate) {
            playerCoverStage.animate().cancel();
            playerLyricsContainer.animate().cancel();
            playerCoverStage.setAlpha(lyricsMode ? 0f : 1f);
            playerCoverStage.setVisibility(lyricsMode ? View.GONE : View.VISIBLE);
            playerLyricsContainer.setAlpha(lyricsMode ? 1f : 0f);
            playerLyricsContainer.setVisibility(lyricsMode ? View.VISIBLE : View.GONE);
            if (lyricsMode && now != null && now.track() != null) ensureLyricsLoaded(now.track());
            return;
        }
        View show = lyricsMode ? playerLyricsContainer : playerCoverStage;
        View hide = lyricsMode ? playerCoverStage : playerLyricsContainer;
        hide.animate().cancel();
        show.animate().cancel();
        if (lyricsMode) {
            hide.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(180L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(2f))
                    .withEndAction(() -> {
                        hide.setVisibility(View.GONE);
                        hide.setScaleX(1f);
                        hide.setScaleY(1f);
                    }).start();
            show.setAlpha(0f);
            show.setTranslationY(dp(16));
            show.setVisibility(View.VISIBLE);
            show.animate().alpha(1f).translationY(0f).setDuration(240L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(2f)).start();
        } else {
            hide.animate().alpha(0f).translationY(dp(10)).setDuration(170L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(2f))
                    .withEndAction(() -> {
                        hide.setVisibility(View.GONE);
                        hide.setTranslationY(0f);
                    }).start();
            show.setAlpha(0f);
            show.setScaleX(0.94f);
            show.setScaleY(0.94f);
            show.setVisibility(View.VISIBLE);
            show.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(2f)).start();
        }
        if (lyricsMode && now != null && now.track() != null) {
            ensureLyricsLoaded(now.track());
            if (playerLyricsView != null) playerLyricsView.setPosition(now.position());
        }
    }

    private void ensureLyricsLoaded(Catalog.Track track) {
        if (track == null || playerLyricsView == null) return;
        Catalog.Track target = lyricsTargetTrack(track);
        long actualDuration = now != null && now.duration() > 0 ? now.duration() : target.duration();
        String key = Lyrics.cacheKey(target);
        Lyrics.Document cached = Lyrics.cached(key);
        if (cached != null) {
            if (!key.equals(lyricsTrackKey)) {
                lyricsTrackKey = key;
                long savedOffset = savedLyricsOffset(key);
                playerLyricsView.setOffsetMs(savedOffset);
                playerLyricsView.setDocument(cached, now == null ? 0L : now.position());
                syncLyricsToolbar();
            }
            return;
        }
        if (key.equals(lyricsTrackKey)) return;
        lyricsTrackKey = key;
        if (lyricsTask != null) lyricsTask.cancel(true);
        playerLyricsView.setOffsetMs(savedLyricsOffset(key));
        playerLyricsView.setLoading(true);
        syncLyricsToolbar();
        lyricsTask = lyricsPool.submit(() -> {
            Lyrics.Document fetched;
            try {
                fetched = Lyrics.fetch(target, actualDuration);
            } catch (Throwable ignored) {
                fetched = Lyrics.Document.EMPTY;
            }
            Lyrics.Document doc = fetched;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || !key.equals(lyricsTrackKey) || playerLyricsView == null) return;
                playerLyricsView.setDocument(doc, now == null ? 0L : now.position());
                syncLyricsToolbar();
            });
        });
    }

    private void updatePlayer() {
        if (playerTitle == null || now == null) return;
        Catalog.Track track = now.track();
        if (track == null) {
            render();
            return;
        }
        boolean casting = now.output() != null;
        boolean playing = now.state() == PlaybackState.STATE_PLAYING;
        if (now.artwork() != playerArtwork) {
            boolean hadPreviousArt = playerArtwork != null;
            playerArtwork = now.artwork();
            if (playerArt != null) playerArt.setImageBitmap(playerArtwork);
            if (playerLyricsArt != null) playerLyricsArt.setImageBitmap(playerArtwork);
            if (playerBackdrop != null) playerBackdrop.setArtwork(playerArtwork, accent);
            if (hadPreviousArt && playerCover != null && !playerLyricsMode) {
                playerCover.animate().cancel();
                float targetScale = playing ? 1f : 0.90f;
                float startDx = coverSwipeDir != 0 ? (coverSwipeDir > 0 ? dp(28) : -dp(28)) : 0f;
                coverSwipeDir = 0;
                playerCover.setTranslationX(startDx);
                playerCover.setRotation(0f);
                playerCover.setScaleX(targetScale * 0.95f);
                playerCover.setScaleY(targetScale * 0.95f);
                playerCover.setAlpha(0.72f);
                playerCover.animate().translationX(0f).rotation(0f).scaleX(targetScale).scaleY(targetScale).alpha(1f)
                        .setDuration(240L)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(2.2f))
                        .start();
            }
        }
        if (playerBackdrop != null) {
            playerBackdrop.setPlaying(playing);
        }
        if (playerCover != null && playerCoverScaledUp != playing) {
            playerCoverScaledUp = playing;
            float s = playing ? 1f : 0.90f;
            playerCover.animate().translationX(0f).rotation(0f).scaleX(s).scaleY(s).setDuration(300L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
        if (playerLyricsView != null) {
            playerLyricsView.setPalette(0xF5FFFFFF, 0xB8FFFFFF, 0xFFFFFFFF);
            ensureLyricsLoaded(track);
            if (!dragging) playerLyricsView.setPosition(now.position());
        }
        syncSleepPill();
        setTextIfChanged(playerTitle, track.title());
        String artistText = track.artist().isEmpty() ? "未知艺人" : track.artist();
        setTextIfChanged(playerArtist, artistText + " ›");
        if (playerLyricsTitle != null) setTextIfChanged(playerLyricsTitle, track.title());
        if (playerLyricsArtist != null) setTextIfChanged(playerLyricsArtist, artistText);
        boolean favorite = now.song() != null && favoriteIndex(now.song()) >= 0;
        playerFavorite.change(favorite ? "heart-fill" : "heart", favorite ? "取消收藏" : "收藏歌曲");
        playerFavorite.setSelected(favorite);
        playerFavorite.recolor(favorite ? 0xFFFF6B6B : 0xF5FFFFFF);
        // Clickable Source & Quality Pill right under Song Title & Artist
        if (playerSourceRibbon != null && playerSourceText != null) {
            boolean failed = now.state() == PlaybackState.STATE_ERROR;
            String replacement = (playback == null || now.song() == null) ? "" : playback.replacementSource(now.song());
            String activeSource = replacement.isEmpty() ? track.source() : replacement;
            String shortPlat = SourcePreferences.shortName(activeSource);
            String qText = compactQualityLabel(now.quality());
            if (failed) {
                playerSourceRibbon.setBackground(outline(0x3AEB4D42, 99, 0x78EB4D42));
                playerQuality.setVisibility(View.GONE);
                playerSourceText.setTextColor(0xFFFFE4E2);
                setTextIfChanged(playerSourceText, shortPlat + " 暂不可播 · 切换 ▾");
            } else {
                playerSourceRibbon.setBackground(outline(0x24FFFFFF, 99, 0x36FFFFFF));
                if (!qText.isEmpty()) {
                    playerQuality.setVisibility(View.VISIBLE);
                    setTextIfChanged(playerQuality, shortPlat + " ·");
                    playerSourceText.setTextColor(0xF5FFFFFF);
                    setTextIfChanged(playerSourceText, qText + " ▾");
                } else {
                    playerQuality.setVisibility(View.GONE);
                    playerSourceText.setTextColor(0xF5FFFFFF);
                    setTextIfChanged(playerSourceText, shortPlat + " ▾");
                }
            }
        }

        // Inline DLNA / Sonos Volume Strip
        if (playerSonosInline != null) {
            playerSonosInline.setVisibility(casting ? View.VISIBLE : View.GONE);
            if (casting) {
                setTextIfChanged(playerSonosName, now.output().name());
                if (!volumeDragging && now.volume() >= 0) {
                    playerSonosVolume.setProgress(now.volume());
                    playerSonosVolumeText.setText(now.volume() + "%");
                }
            }
        }

        syncOutputPill(playerOutputPill, playerOutputPillDot, playerOutputPillLabel, true);
        if (playerWaveSeek != null) {
            playerWaveSeek.setEnabled(now.duration() > 0);
            playerWaveSeek.setColors(0xF5FFFFFF, 0x3DFFFFFF);
            if (!dragging) playerWaveSeek.setProgress(now.position(), now.duration());
        }
        playerDuration.setText(formatTime(now.duration()));
        if (!dragging) playerElapsed.setText(formatTime(now.position()));

        boolean active = now.state() == PlaybackState.STATE_PLAYING || now.state() == PlaybackState.STATE_BUFFERING;
        playerPlay.change(active ? "pause" : "play", active ? "暂停" : "播放");
        playerPrevious.setEnabled(now.hasPrevious() || now.position() > 3_000);
        playerNext.setEnabled(now.hasNext());
        String modeIcon = switch (now.mode()) {
            case SHUFFLE -> "shuffle";
            case REPEAT_ONE -> "repeat-one";
            default -> "repeat";
        };
        playerMode.change(modeIcon, "播放方式：" + now.mode().label + "，点按切换");
        if (playerMode.isSelected() != (now.mode() != PlaybackOrder.Mode.SEQUENTIAL)) {
            playerMode.setSelected(now.mode() != PlaybackOrder.Mode.SEQUENTIAL);
            playerMode.recolor(playerMode.isSelected() ? 0xFFFFFFFF : 0xA8FFFFFF);
        }
        String status = now.message();
        if (status.isEmpty() && now.state() == PlaybackState.STATE_BUFFERING) status = "正在缓冲…";
        boolean failed = now.state() == PlaybackState.STATE_ERROR;
        boolean showingModeBanner = !failed && status.isEmpty() && !playerModeBanner.isEmpty();
        if (showingModeBanner) status = playerModeBanner;
        if (failed) {
            status = (status.isEmpty() ? "暂不可播" : status) + " · 点击切换来源";
            playerMessage.setBackground(shape(0x36EB4D42, 99));
            playerMessage.setTextColor(0xFFFFDAD7);
        } else if (showingModeBanner) {
            playerMessage.setBackground(shape(0x26FFFFFF, 99));
            playerMessage.setTextColor(0xF5FFFFFF);
        } else {
            playerMessage.setBackground(null);
            playerMessage.setTextColor(0xB8FFFFFF);
        }
        playerMessage.setClickable(failed);
        playerMessage.setText(status);
        playerMessage.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void cycleMode() {
        if (playback == null || now == null) return;
        PlaybackOrder.Mode[] modes = PlaybackOrder.Mode.values();
        PlaybackOrder.Mode next = modes[(now.mode().ordinal() + 1) % modes.length];
        playerModeBanner = next.label;
        hudHandler.removeCallbacks(clearModeBanner);
        hudHandler.postDelayed(clearModeBanner, 1_200L);
        playback.changeMode(next);
        if (page == Page.PLAYER) updatePlayer();
    }

    private void showQueue() {
        if (playback == null || now == null) return;
        showSheet("播放队列", (dialog, content) -> {
            queueRows = content;
            renderQueueRows();
        });
    }

    private void renderQueueRows() {
        LinearLayout content = queueRows;
        Dialog dialog = sheet;
        if (content == null || dialog == null || playback == null || now == null) return;
        content.removeAllViews();
        List<Catalog.Song> currentQueue = playback.queue();
        List<Integer> order = playback.queueOrder();
        if (order.isEmpty() || currentQueue.isEmpty()) {
            content.addView(label("当前播放队列为空", 14, muted, false), matchWrap());
            return;
        }
        // Top action bar: Auto-Roam toggle + Save as Playlist + Clear Queue
        LinearLayout topBar = row();
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.addView(label("共 " + order.size() + " 首", 13, muted, true), weight());
        boolean roaming = playback.isRoaming();
        TextView roamToggle = single(roaming ? "漫游中" : "自动漫游", 11.5f, roaming ? onAccent : muted, true);
        roamToggle.setPadding(dp(10), dp(5), dp(10), dp(5));
        roamToggle.setBackground(roaming ? shape(accent, 99) : outline(surface, 99, line));
        roamToggle.setOnClickListener(v -> {
            playback.setRoamingEnabled(!roaming);
            Toast.makeText(this, !roaming ? "已开启播完自动漫游" : "已关闭自动漫游", Toast.LENGTH_SHORT).show();
            renderQueueRows();
        });
        topBar.addView(roamToggle, sized(-2, -2));
        topBar.addView(new View(this), sized(6, 1));
        TextView saveAsList = single("存为歌单", 12, accent, true);
        saveAsList.setPadding(dp(12), dp(6), dp(12), dp(6));
        saveAsList.setBackground(ripple(soft, 99));
        saveAsList.setOnClickListener(v -> {
            List<Catalog.Song> snapshotSongs = new ArrayList<>();
            for (int idx : order) {
                if (idx >= 0 && idx < currentQueue.size()) snapshotSongs.add(currentQueue.get(idx));
            }
            dialog.dismiss();
            namePlaylist(null, created -> {
                int added = 0;
                for (Catalog.Song s : snapshotSongs) {
                    if (library.add(created, s)) added++;
                }
                Toast.makeText(this, "已保存 " + added + " 首到歌单「" + created.name() + "」", Toast.LENGTH_SHORT).show();
                if (tab == Tab.MINE) render();
            });
        });
        topBar.addView(saveAsList, sized(-2, -2));
        topBar.addView(new View(this), sized(8, 1));
        TextView clearBtn = single("清空队列", 12, dangerColor, true);
        clearBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        clearBtn.setBackground(ripple(theme.dangerSoft, 99));
        clearBtn.setOnClickListener(v -> {
            dialog.dismiss();
            playback.clearQueue();
            if (page == Page.PLAYER) onBackPressed();
            Toast.makeText(this, "已清空播放队列", Toast.LENGTH_SHORT).show();
        });
        topBar.addView(clearBtn, sized(-2, -2));
        content.addView(topBar, matchWrap());
        gap(content, 8);

        for (int index : order) {
            if (index < 0 || index >= currentQueue.size()) continue;
            Catalog.Track track = currentQueue.get(index).first();
            boolean selected = index == now.index();
            LinearLayout entry = sheetRow(selected ? "wave" : "note", track.title(), track.artist(), selected, () -> {
                dialog.dismiss();
                if (playback != null) {
                    keepService();
                    playback.jumpTo(index);
                }
            });
            if (!selected) {
                Glyph pinNext = icon("chevron-up", "置顶为下一首", muted, () -> {
                    if (playback != null && playback.moveQueueItemNext(index)) {
                        Toast.makeText(this, "已置顶为下一首播放", Toast.LENGTH_SHORT).show();
                        renderQueueRows();
                    }
                });
                pinNext.setGlyphSize(17);
                entry.addView(pinNext, sized(40, 40));
            }
            Glyph removeBtn = icon("close", "移出队列", muted, () -> {
                if (playback != null && playback.removeFromQueue(index)) {
                    if (playback.queue().isEmpty()) {
                        dialog.dismiss();
                        if (page == Page.PLAYER) onBackPressed();
                    } else {
                        renderQueueRows();
                    }
                }
            });
            removeBtn.setGlyphSize(16);
            entry.addView(removeBtn, sized(40, 40));
            content.addView(entry, matchWrap());
        }
    }

    private void play(List<Catalog.Song> songs, int index, PlaybackOrder.Mode mode) {
        if (playback == null || index < 0 || index >= songs.size()) return;
        Catalog.Song selected = songs.get(index);
        if (selected.first().needsSearch()) {
            Catalog.Track saved = selected.first();
            runSearch((saved.title() + " " + saved.artist()).trim());
            return;
        }
        if (!canPlay(selected)) {
            Toast.makeText(this, "暂无可用音源", Toast.LENGTH_SHORT).show();
            return;
        }
        List<Catalog.Song> queue = new ArrayList<>();
        int selectedIndex = 0;
        for (int i = 0; i < songs.size(); i++) {
            Catalog.Song song = playableSong(songs.get(i));
            if (song == null) continue;
            if (i == index) selectedIndex = queue.size();
            queue.add(song);
        }
        if (chartPreparing) {
            cancelChartPlay();
            render();
        }
        String prevOrigin = activeOriginKey;
        if (page == Page.DAILY_MIX) activeOriginKey = "daily_mix";
        else if (page == Page.FAVORITES) activeOriginKey = "favorites";
        else if (page == Page.CHART && activeChart != null) activeOriginKey = "chart:" + activeChart.platform() + ":" + activeChart.id();
        else if (page == Page.DISCOVER_PLAYLIST && activeRemoteList != null) activeOriginKey = "remote:" + activeRemoteList.platform() + ":" + activeRemoteList.id();
        else if (page == Page.MAIN && tab == Tab.MINE && activeList != null) activeOriginKey = "playlist:" + activeList.id();
        else if (page == Page.MAIN && tab == Tab.SEARCH) activeOriginKey = "";
        else if (page == Page.CATEGORY) activeOriginKey = "";
        if (!java.util.Objects.equals(prevOrigin, activeOriginKey) && page != Page.MAIN) {
            browseDirty = true;
        }
        if (activeOriginKey.startsWith("playlist:") || activeOriginKey.startsWith("remote:")) {
            recordPlayedOrigin(activeOriginKey);
        }

        keepService();
        playback.play(queue, selectedIndex, mode);
        syncOriginCards();
        if (page != Page.PLAYER) enter(Page.PLAYER);
    }

    private void keepService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, 101);
        }
        startForegroundService(new Intent(this, PlaybackService.class));
    }

    private void toggleFavorite(Catalog.Song song) {
        int stored = favoriteIndex(song);
        boolean added = stored < 0;
        if (stored >= 0) favorites.remove(stored);
        else {
            favorites.add(0, song);
            if (tasteProfile != null) tasteProfile.recordFavorite(song);
        }
        saveFavorites();
        if (page == Page.PLAYER) {
            updatePlayer();
            if (added && playerFavorite != null) {
                playerFavorite.animate().cancel();
                playerFavorite.setScaleX(0.76f);
                playerFavorite.setScaleY(0.76f);
                playerFavorite.animate().scaleX(1f).scaleY(1f)
                        .setDuration(280L)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(3.2f))
                        .start();
            }
        }
        if (page == Page.FAVORITES) renderKeepingScroll();
        else if (tab == Tab.MINE) refreshBrowse();
    }

    private void saveFavorites() {
        JSONArray data = new JSONArray();
        try {
            for (Catalog.Song saved : favorites) data.put(saved.json());
            getPreferences(MODE_PRIVATE).edit().putString("favorites", data.toString()).apply();
        } catch (Exception failed) {
            Toast.makeText(this, "收藏保存失败", Toast.LENGTH_SHORT).show();
        }
    }

    private int favoriteIndex(Catalog.Song song) {
        for (int i = 0; i < favorites.size(); i++) {
            Catalog.Song favorite = favorites.get(i);
            if (song.equals(favorite)) return i;
            for (Catalog.Track saved : favorite.tracks()) {
                if (song.tracks().stream().anyMatch(track -> saved.needsSearch() || track.needsSearch()
                        ? Catalog.sameRecording(track, saved) : track.audio().equals(saved.audio()))) return i;
            }
        }
        return -1;
    }

    private void refreshFavorites(List<Catalog.Song> found) {
        boolean changed = false;
        for (int i = 0; i < favorites.size(); i++) {
            Catalog.Track old = favorites.get(i).first();
            if (!old.needsSearch()) continue;
            for (Catalog.Song song : found) {
                if (!song.first().blocksDirectPlayback() && Catalog.sameRecording(old, song.first())) {
                    favorites.set(i, song);
                    changed = true;
                    break;
                }
            }
        }
        if (changed) {
            saveFavorites();
            if (page == Page.FAVORITES) renderKeepingScroll();
        else if (tab == Tab.MINE) refreshBrowse();
        }
    }

    private void loadRecentPlayedOrigins() {
        recentPlayedOrigins.clear();
        String raw = getPreferences(MODE_PRIVATE).getString("recent_played_origins", "");
        if (raw == null || raw.isEmpty()) return;
        for (String item : raw.split("\\|")) {
            if (!item.isEmpty() && !recentPlayedOrigins.contains(item)) recentPlayedOrigins.add(item);
        }
    }

    private void recordPlayedOrigin(String originKey) {
        if (originKey == null || originKey.isEmpty()) return;
        recentPlayedOrigins.remove(originKey);
        recentPlayedOrigins.add(0, originKey);
        while (recentPlayedOrigins.size() > 10) recentPlayedOrigins.remove(recentPlayedOrigins.size() - 1);
        getPreferences(MODE_PRIVATE).edit()
                .putString("recent_played_origins", String.join("|", recentPlayedOrigins))
                .apply();
        if (page != Page.MAIN) browseDirty = true;
    }

    private void loadFavorites() {
        try {
            JSONArray saved = new JSONArray(getPreferences(MODE_PRIVATE).getString("favorites", "[]"));
            for (int i = 0; i < saved.length(); i++) {
                JSONArray rows = saved.optJSONArray(i);
                if (rows == null) continue;
                Catalog.Song song = Catalog.Song.from(rows);
                if (!song.tracks().isEmpty()) favorites.add(song);
            }
        } catch (Exception unreadable) {
            // A malformed entry must not prevent opening the app.
        }
    }

    private void hideKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        searchInput.clearFocus();
    }

    private String formatTime(long millis) {
        return String.format(Locale.ROOT, "%d:%02d", millis / 60_000, millis / 1_000 % 60);
    }

    private static void setTextIfChanged(TextView label, String text) {
        if (!TextUtils.equals(label.getText(), text)) label.setText(text);
    }

    private TextView label(String value, float size, int color, boolean bold) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        label.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        label.setIncludeFontPadding(false);
        return label;
    }

    private TextView single(String value, float size, int color, boolean bold) {
        TextView text = label(value, size, color, bold);
        text.setMaxLines(1);
        text.setEllipsize(TextUtils.TruncateAt.END);
        return text;
    }

    private TextView pill(String value, Runnable action) {
        TextView button = label(value, 14, accent, true);
        button.setGravity(Gravity.CENTER);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private TextView actionRow(String value, Runnable action) {
        TextView button = pill(value, action);
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setBackground(ripple(surface, 11));
        button.setPadding(dp(10), 0, dp(10), 0);
        return button;
    }

    private Glyph icon(String kind, String description, int color, Runnable action) {
        Glyph glyph = new Glyph(kind, color);
        glyph.setContentDescription(description);
        glyph.setBackground(ripple(Color.TRANSPARENT, 24));
        glyph.setOnClickListener(view -> action.run());
        return glyph;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private GradientDrawable outline(int color, int radius, int stroke) {
        GradientDrawable background = shape(color, radius);
        background.setStroke(dp(1), stroke);
        return background;
    }

    private RippleDrawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(((accent & 0x00ffffff) | 0x22000000)), shape(color, radius), shape(Color.WHITE, radius));
    }

    private int dp(float value) { return Math.round(getResources().getDisplayMetrics().density * value); }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1f); }
    private LinearLayout.LayoutParams matchWrap() { return new LinearLayout.LayoutParams(-1, -2); }
    private LinearLayout.LayoutParams sized(int w, int h) {
        return new LinearLayout.LayoutParams(w < 0 ? w : dp(w), h < 0 ? h : dp(h));
    }
    private void gap(LinearLayout parent, int height) { parent.addView(new View(this), sized(1, height)); }

    @Override protected void onDestroy() {
        chartRefreshHandler.removeCallbacks(chartRefreshCheck);
        root.removeCallbacks(artworkPrefetch);
        if (sheet != null) sheet.dismiss();
        if (playback != null) playback.observe(null);
        unbindService(link);
        if (searchTask != null) searchTask.cancel(true);
        if (playlistSearchTask != null) playlistSearchTask.cancel(true);
        if (remoteListTask != null) remoteListTask.cancel(true);
        cancelChartPlay();
        tasks.shutdownNow();
        providers.shutdownNow();
        artwork.shutdownNow();
        lyricsPool.shutdownNow();
        super.onDestroy();
    }

    private final class Glyph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private int color;
        private int glyphSize = 24;
        private String kind;

        Glyph(String kind, int color) {
            super(MainActivity.this);
            this.kind = kind;
            this.color = color;
        }

        void recolor(int color) {
            if (this.color == color) return;
            this.color = color;
            invalidate();
        }

        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }

        void change(String kind, String description) {
            if (!this.kind.equals(kind)) {
                this.kind = kind;
                invalidate();
            }
            if (!description.contentEquals(getContentDescription() == null ? "" : getContentDescription())) setContentDescription(description);
        }

        void setGlyphSize(int size) {
            glyphSize = size;
            invalidate();
        }

        @Override public CharSequence getAccessibilityClassName() {
            return isClickable() ? android.widget.Button.class.getName() : super.getAccessibilityClassName();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float pixels = dp(glyphSize);
            canvas.save();
            canvas.translate((getWidth() - pixels) / 2, (getHeight() - pixels) / 2);
            canvas.scale(pixels / 24, pixels / 24);
            paint.setColor(color);
            paint.setAlpha(isEnabled() ? 255 : 83);
            paint.setStrokeWidth(1.8f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStyle(Paint.Style.STROKE);
            path.reset();
            switch (kind) {
                case "back", "forward":
                    float direction = kind.equals("back") ? 1 : -1;
                    path.moveTo(12 + 3 * direction, 5);
                    path.lineTo(12 - 4 * direction, 12);
                    path.lineTo(12 + 3 * direction, 19);
                    canvas.drawPath(path, paint);
                    break;
                case "close", "check":
                    if (kind.equals("close")) {
                        canvas.drawLine(6, 6, 18, 18, paint);
                        canvas.drawLine(18, 6, 6, 18, paint);
                    } else {
                        path.moveTo(5, 12);
                        path.lineTo(10, 17);
                        path.lineTo(19, 7);
                        canvas.drawPath(path, paint);
                    }
                    break;
                case "chevron-up", "chevron-down":
                    float outer = kind.equals("chevron-up") ? 15 : 9;
                    float middle = kind.equals("chevron-up") ? 9 : 15;
                    path.moveTo(6, outer);
                    path.lineTo(12, middle);
                    path.lineTo(18, outer);
                    canvas.drawPath(path, paint);
                    break;
                case "clock", "clock-15", "clock-30", "clock-60":
                    canvas.drawCircle(12, 12, 8.5f, paint);
                    if (kind.equals("clock-15")) {
                        // 12 o'clock to 3 o'clock (15 min)
                        path.moveTo(12, 7.2f);
                        path.lineTo(12, 12);
                        path.lineTo(16.8f, 12);
                        canvas.drawPath(path, paint);
                    } else if (kind.equals("clock-30")) {
                        // 12 o'clock to 6 o'clock (30 min)
                        path.moveTo(12, 7.2f);
                        path.lineTo(12, 16.8f);
                        canvas.drawPath(path, paint);
                        paint.setStyle(Paint.Style.FILL);
                        canvas.drawCircle(12, 12, 1.3f, paint);
                        paint.setStyle(Paint.Style.STROKE);
                    } else if (kind.equals("clock-60")) {
                        // Full 60-min dial: vertical hand at 12 o'clock + top tick accent
                        path.moveTo(12, 6.6f);
                        path.lineTo(12, 12);
                        canvas.drawPath(path, paint);
                        paint.setStyle(Paint.Style.FILL);
                        canvas.drawCircle(12, 12, 1.5f, paint);
                        canvas.drawCircle(12, 6.2f, 1.0f, paint);
                        paint.setStyle(Paint.Style.STROKE);
                    } else {
                        path.moveTo(12, 7.5f);
                        path.lineTo(12, 12);
                        path.lineTo(15.5f, 14);
                        canvas.drawPath(path, paint);
                    }
                    break;
                case "compass":
                    canvas.drawCircle(12, 12, 8.5f, paint);
                    path.moveTo(15.8f, 8.2f);
                    path.lineTo(13.7f, 13.7f);
                    path.lineTo(8.2f, 15.8f);
                    path.lineTo(10.3f, 10.3f);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                case "user":
                    canvas.drawCircle(12f, 8.2f, 3.6f, paint);
                    path.moveTo(5.2f, 19.2f);
                    path.cubicTo(5.2f, 15.4f, 8.2f, 13.8f, 12f, 13.8f);
                    path.cubicTo(15.8f, 13.8f, 18.8f, 15.4f, 18.8f, 19.2f);
                    canvas.drawPath(path, paint);
                    break;
                case "gear":
                    // Scheme A: Continuous closed 6-lobe smooth Lucide/SF-Symbols rounded gear
                    final int lobes = 6;
                    final float rOuter = 8.9f;
                    final float rInner = 6.7f;
                    final float halfTooth = 0.24f;
                    final float halfSlope = 0.14f;
                    for (int i = 0; i < lobes; i++) {
                        double base = (i * 2.0 * Math.PI) / lobes - Math.PI / 2.0;
                        double nextBase = ((i + 1) * 2.0 * Math.PI) / lobes - Math.PI / 2.0;
                        double a0 = base - halfTooth;
                        double a1 = base + halfTooth;
                        double a2 = a1 + halfSlope;
                        double a3 = nextBase - halfTooth - halfSlope;
                        float x0 = 12f + (float) (rOuter * Math.cos(a0));
                        float y0 = 12f + (float) (rOuter * Math.sin(a0));
                        float xMid = 12f + (float) ((rOuter + 0.55f) * Math.cos(base));
                        float yMid = 12f + (float) ((rOuter + 0.55f) * Math.sin(base));
                        float x1 = 12f + (float) (rOuter * Math.cos(a1));
                        float y1 = 12f + (float) (rOuter * Math.sin(a1));
                        float x2 = 12f + (float) (rInner * Math.cos(a2));
                        float y2 = 12f + (float) (rInner * Math.sin(a2));
                        double vMid = (a2 + a3) * 0.5;
                        float xvMid = 12f + (float) ((rInner - 0.35f) * Math.cos(vMid));
                        float yvMid = 12f + (float) ((rInner - 0.35f) * Math.sin(vMid));
                        float x3 = 12f + (float) (rInner * Math.cos(a3));
                        float y3 = 12f + (float) (rInner * Math.sin(a3));
                        if (i == 0) path.moveTo(x0, y0);
                        else path.lineTo(x0, y0);
                        path.quadTo(xMid, yMid, x1, y1);
                        path.lineTo(x2, y2);
                        path.quadTo(xvMid, yvMid, x3, y3);
                    }
                    path.close();
                    canvas.drawPath(path, paint);
                    canvas.drawCircle(12f, 12f, 3.1f, paint);
                    break;
                case "sun":
                    canvas.drawCircle(12, 12, 4, paint);
                    for (int ray = 0; ray < 8; ray++) {
                        canvas.save();
                        canvas.rotate(ray * 45, 12, 12);
                        canvas.drawLine(12, 2.5f, 12, 5, paint);
                        canvas.restore();
                    }
                    break;
                case "moon":
                    path.moveTo(15, 3.5f);
                    path.cubicTo(7, 1, 2.8f, 8.2f, 4.4f, 14.7f);
                    path.cubicTo(6, 21, 16.5f, 23.1f, 20.1f, 15.2f);
                    path.cubicTo(13.1f, 16.6f, 8.6f, 8.8f, 15, 3.5f);
                    canvas.drawPath(path, paint);
                    break;
                case "device":
                    canvas.drawRoundRect(7, 3, 17, 21, 2.5f, 2.5f, paint);
                    canvas.drawLine(11, 17.5f, 13, 17.5f, paint);
                    break;
                case "queue", "add-list", "order":
                    canvas.drawLine(4, 6, 20, 6, paint);
                    canvas.drawLine(4, 12, kind.equals("queue") ? 20 : 12, 12, paint);
                    canvas.drawLine(4, 18, kind.equals("queue") ? 15 : 10, 18, paint);
                    if (kind.equals("add-list")) {
                        canvas.drawLine(13, 16, 21, 16, paint);
                        canvas.drawLine(17, 12, 17, 20, paint);
                    } else if (kind.equals("order")) triangle(canvas, 15, 12, 21, 16, 15, 20);
                    break;
                case "player-queue":
                    canvas.drawLine(4f, 6.5f, 19.5f, 6.5f, paint);
                    canvas.drawLine(4f, 11.5f, 14.5f, 11.5f, paint);
                    canvas.drawLine(4f, 16.5f, 11.5f, 16.5f, paint);
                    triangle(canvas, 15.2f, 13.2f, 20.2f, 16.2f, 15.2f, 19.2f);
                    break;
                case "repeat":
                    path.moveTo(18, 3); path.lineTo(21, 6); path.lineTo(18, 9);
                    path.moveTo(21, 6); path.lineTo(8, 6); path.quadTo(4, 6, 4, 11);
                    path.moveTo(7, 15); path.lineTo(4, 18); path.lineTo(7, 21);
                    path.moveTo(4, 18); path.lineTo(16, 18); path.quadTo(20, 18, 20, 13);
                    canvas.drawPath(path, paint);
                    break;
                case "shuffle":
                    path.moveTo(4, 6);
                    path.cubicTo(11, 6, 13, 18, 19, 18);
                    path.moveTo(4, 18);
                    path.cubicTo(11, 18, 13, 6, 19, 6);
                    path.moveTo(16.5f, 3.5f); path.lineTo(20, 6); path.lineTo(16.5f, 8.5f);
                    path.moveTo(16.5f, 15.5f); path.lineTo(20, 18); path.lineTo(16.5f, 20.5f);
                    canvas.drawPath(path, paint);
                    break;
                case "repeat-one":
                    path.moveTo(18f, 3.2f); path.lineTo(20.8f, 6f); path.lineTo(18f, 8.8f);
                    path.moveTo(20.8f, 6f); path.lineTo(8f, 6f); path.quadTo(4f, 6f, 4f, 10.5f);
                    path.moveTo(6.8f, 15.2f); path.lineTo(4f, 18f); path.lineTo(6.8f, 20.8f);
                    path.moveTo(4f, 18f); path.lineTo(16f, 18f); path.quadTo(20f, 18f, 20f, 13.5f);
                    path.moveTo(11f, 10.6f); path.lineTo(12.4f, 9.6f); path.lineTo(12.4f, 14.4f);
                    canvas.drawPath(path, paint);
                    break;
                case "edit":
                    path.moveTo(4.5f, 19.5f); path.lineTo(8.4f, 18.7f);
                    path.lineTo(18.6f, 8.5f); path.quadTo(19.6f, 7.5f, 18.6f, 6.5f);
                    path.lineTo(17.5f, 5.4f); path.quadTo(16.5f, 4.4f, 15.5f, 5.4f);
                    path.lineTo(5.3f, 15.6f); path.close();
                    canvas.drawPath(path, paint);
                    break;
                case "trash":
                    canvas.drawLine(4.5f, 6.5f, 19.5f, 6.5f, paint);
                    path.moveTo(9.2f, 6.5f); path.lineTo(9.8f, 4.2f); path.lineTo(14.2f, 4.2f); path.lineTo(14.8f, 6.5f);
                    path.moveTo(6.5f, 6.5f); path.lineTo(7.4f, 18.6f); path.quadTo(7.5f, 20f, 9f, 20f);
                    path.lineTo(15f, 20f); path.quadTo(16.5f, 20f, 16.6f, 18.6f); path.lineTo(17.5f, 6.5f);
                    canvas.drawPath(path, paint);
                    canvas.drawLine(10.2f, 10.2f, 10.4f, 16.4f, paint);
                    canvas.drawLine(13.8f, 10.2f, 13.6f, 16.4f, paint);
                    break;
                case "folder":
                    path.moveTo(4f, 7.5f);
                    path.quadTo(4f, 5.8f, 5.7f, 5.8f);
                    path.lineTo(9.4f, 5.8f);
                    path.lineTo(11.2f, 8f);
                    path.lineTo(18.3f, 8f);
                    path.quadTo(20f, 8f, 20f, 9.7f);
                    path.lineTo(20f, 17.3f);
                    path.quadTo(20f, 19f, 18.3f, 19f);
                    path.lineTo(5.7f, 19f);
                    path.quadTo(4f, 19f, 4f, 17.3f);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                case "backup":
                    path.moveTo(5f, 14.5f); path.lineTo(5f, 18f); path.quadTo(5f, 19.5f, 6.5f, 19.5f);
                    path.lineTo(17.5f, 19.5f); path.quadTo(19f, 19.5f, 19f, 18f); path.lineTo(19f, 14.5f);
                    path.moveTo(12f, 14.8f); path.lineTo(12f, 5f);
                    path.moveTo(8.2f, 8.6f); path.lineTo(12f, 4.8f); path.lineTo(15.8f, 8.6f);
                    canvas.drawPath(path, paint);
                    break;
                case "restore":
                    path.moveTo(5f, 14.5f); path.lineTo(5f, 18f); path.quadTo(5f, 19.5f, 6.5f, 19.5f);
                    path.lineTo(17.5f, 19.5f); path.quadTo(19f, 19.5f, 19f, 18f); path.lineTo(19f, 14.5f);
                    path.moveTo(12f, 4.8f); path.lineTo(12f, 14.5f);
                    path.moveTo(8.2f, 11f); path.lineTo(12f, 14.8f); path.lineTo(15.8f, 11f);
                    canvas.drawPath(path, paint);
                    break;
                case "link":
                    path.moveTo(10.2f, 13.8f); path.lineTo(13.8f, 10.2f);
                    canvas.drawPath(path, paint);
                    canvas.save();
                    canvas.rotate(-45f, 12f, 12f);
                    canvas.drawRoundRect(3.6f, 9.2f, 10.6f, 14.8f, 2.8f, 2.8f, paint);
                    canvas.drawRoundRect(13.4f, 9.2f, 20.4f, 14.8f, 2.8f, 2.8f, paint);
                    canvas.restore();
                    break;
                case "layers":
                    path.moveTo(12f, 4f);
                    path.lineTo(20.5f, 8.5f);
                    path.lineTo(12f, 13f);
                    path.lineTo(3.5f, 8.5f);
                    path.close();
                    canvas.drawPath(path, paint);
                    path.reset();
                    path.moveTo(3.5f, 13f);
                    path.lineTo(12f, 17.5f);
                    path.lineTo(20.5f, 13f);
                    canvas.drawPath(path, paint);
                    path.reset();
                    path.moveTo(3.5f, 17f);
                    path.lineTo(12f, 21f);
                    path.lineTo(20.5f, 17f);
                    canvas.drawPath(path, paint);
                    break;
                case "sliders":
                    canvas.drawLine(5, 20, 5, 14, paint);
                    canvas.drawLine(5, 10, 5, 4, paint);
                    canvas.drawCircle(5, 12, 2f, paint);
                    canvas.drawLine(12, 20, 12, 11, paint);
                    canvas.drawLine(12, 7, 12, 4, paint);
                    canvas.drawCircle(12, 9, 2f, paint);
                    canvas.drawLine(19, 20, 19, 16, paint);
                    canvas.drawLine(19, 12, 19, 4, paint);
                    canvas.drawCircle(19, 14, 2f, paint);
                    break;
                case "wave":
                    canvas.drawLine(4, 11, 4, 13, paint);
                    canvas.drawLine(8, 7, 8, 17, paint);
                    canvas.drawLine(12, 4, 12, 20, paint);
                    canvas.drawLine(16, 8, 16, 16, paint);
                    canvas.drawLine(20, 10, 20, 14, paint);
                    break;
                case "code":
                    // Script / LX custom source: </>
                    path.moveTo(8.2f, 8f); path.lineTo(4.2f, 12f); path.lineTo(8.2f, 16f);
                    path.moveTo(15.8f, 8f); path.lineTo(19.8f, 12f); path.lineTo(15.8f, 16f);
                    path.moveTo(13.6f, 6.2f); path.lineTo(10.4f, 17.8f);
                    canvas.drawPath(path, paint);
                    break;
                case "storage":
                    // Cache disk / storage box
                    canvas.drawRoundRect(4f, 5.5f, 20f, 18.5f, 2.8f, 2.8f, paint);
                    canvas.drawLine(4.5f, 13f, 19.5f, 13f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(16.2f, 15.8f, 1.1f, paint);
                    canvas.drawCircle(12.8f, 15.8f, 1.1f, paint);
                    paint.setStyle(Paint.Style.STROKE);
                    break;
                case "sparkles":
                    // Four-point star + accent spark for taste profile / recommendation
                    path.moveTo(11f, 4.2f);
                    path.quadTo(11.4f, 10.6f, 17.8f, 11f);
                    path.quadTo(11.4f, 11.4f, 11f, 17.8f);
                    path.quadTo(10.6f, 11.4f, 4.2f, 11f);
                    path.quadTo(10.6f, 10.6f, 11f, 4.2f);
                    path.close();
                    canvas.drawPath(path, paint);
                    canvas.drawLine(18f, 15.6f, 18f, 19.6f, paint);
                    canvas.drawLine(16f, 17.6f, 20f, 17.6f, paint);
                    break;
                case "radio":
                    // Radio tower / roaming waves
                    canvas.drawCircle(12f, 12f, 1.8f, paint);
                    canvas.drawArc(7.6f, 7.6f, 16.4f, 16.4f, -45f, 90f, false, paint);
                    canvas.drawArc(7.6f, 7.6f, 16.4f, 16.4f, 135f, 90f, false, paint);
                    canvas.drawArc(4.2f, 4.2f, 19.8f, 19.8f, -42f, 84f, false, paint);
                    canvas.drawArc(4.2f, 4.2f, 19.8f, 19.8f, 138f, 84f, false, paint);
                    break;
                case "swap":
                    // Bidirectional source switch arrows
                    path.moveTo(5f, 9f); path.lineTo(19f, 9f);
                    path.moveTo(15.2f, 5.4f); path.lineTo(19f, 9f); path.lineTo(15.2f, 12.6f);
                    path.moveTo(19f, 15.5f); path.lineTo(5f, 15.5f);
                    path.moveTo(8.8f, 11.9f); path.lineTo(5f, 15.5f); path.lineTo(8.8f, 19.1f);
                    canvas.drawPath(path, paint);
                    break;
                case "ban":
                    // Dislike / block circle with diagonal slash
                    canvas.drawCircle(12f, 12f, 8.2f, paint);
                    canvas.drawLine(6.3f, 6.3f, 17.7f, 17.7f, paint);
                    break;
                case "pulse":
                    // Diagnostic heartbeat / latency line
                    path.moveTo(3.5f, 12.5f);
                    path.lineTo(7.2f, 12.5f);
                    path.lineTo(9.8f, 6.2f);
                    path.lineTo(13.4f, 17.8f);
                    path.lineTo(16.2f, 10.5f);
                    path.lineTo(18f, 12.5f);
                    path.lineTo(20.5f, 12.5f);
                    canvas.drawPath(path, paint);
                    break;
                case "plat-netease":
                    // NetEase Cloud: minimalist cloud contour + vinyl center dot
                    path.moveTo(7.2f, 17.5f);
                    path.lineTo(16.8f, 17.5f);
                    path.cubicTo(19.6f, 17.5f, 20.6f, 14.5f, 18.8f, 12.4f);
                    path.cubicTo(18.5f, 8.8f, 15.2f, 6.5f, 11.8f, 7.2f);
                    path.cubicTo(9.3f, 7.6f, 7.6f, 9.5f, 7.3f, 11.7f);
                    path.cubicTo(4.6f, 12.1f, 3.8f, 17.5f, 7.2f, 17.5f);
                    path.close();
                    canvas.drawPath(path, paint);
                    canvas.drawCircle(12f, 13.2f, 1.5f, paint);
                    break;
                case "plat-qq":
                    // QQ Music: circular badge with crisp music note
                    canvas.drawCircle(12f, 12f, 8.4f, paint);
                    path.moveTo(12.2f, 14.5f);
                    path.lineTo(12.2f, 7.8f);
                    path.lineTo(16.2f, 9.2f);
                    canvas.drawPath(path, paint);
                    canvas.drawCircle(10.4f, 14.8f, 1.8f, paint);
                    break;
                case "plat-kuwo":
                    // Kuwo Music: rounded square frame with dynamic acoustic wave
                    canvas.drawRoundRect(4.2f, 4.2f, 19.8f, 19.8f, 4.5f, 4.5f, paint);
                    canvas.drawLine(8.5f, 9.2f, 8.5f, 14.8f, paint);
                    canvas.drawLine(12f, 7.2f, 12f, 16.8f, paint);
                    canvas.drawLine(15.5f, 10.2f, 15.5f, 13.8f, paint);
                    break;
                case "plat-kugou":
                    // Kugou Music: sleek over-ear headphones silhouette
                    canvas.drawArc(4.8f, 5.2f, 19.2f, 19.6f, 180f, 180f, false, paint);
                    canvas.drawRoundRect(4.4f, 12.4f, 8.2f, 18.4f, 1.8f, 1.8f, paint);
                    canvas.drawRoundRect(15.8f, 12.4f, 19.6f, 18.4f, 1.8f, 1.8f, paint);
                    break;
                case "more":
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(5, 12, 1.65f, paint);
                    canvas.drawCircle(12, 12, 1.65f, paint);
                    canvas.drawCircle(19, 12, 1.65f, paint);
                    break;
                case "search":
                    canvas.drawCircle(10, 10, 5.3f, paint);
                    canvas.drawLine(14, 14, 18.5f, 18.5f, paint);
                    break;
                case "cast", "casting":
                    path.moveTo(3, 8); path.lineTo(3, 5); path.lineTo(21, 5);
                    path.lineTo(21, 18); path.lineTo(14, 18);
                    canvas.drawPath(path, paint);
                    canvas.drawArc(-5, 10, 11, 26, -90, 90, false, paint);
                    canvas.drawArc(-1.5f, 13.5f, 7.5f, 22.5f, -90, 90, false, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(3, 18, 1.2f, paint);
                    if (kind.equals("casting")) canvas.drawRoundRect(13, 8, 18, 14, 1, 1, paint);
                    break;
                case "play":
                    triangle(canvas, 8, 5, 19, 12, 8, 19);
                    break;
                case "pause":
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawRoundRect(6.8f, 5.2f, 10.2f, 18.8f, 1.5f, 1.5f, paint);
                    canvas.drawRoundRect(13.8f, 5.2f, 17.2f, 18.8f, 1.5f, 1.5f, paint);
                    break;
                case "previous", "next":
                    boolean next = kind.equals("next");
                    canvas.drawLine(next ? 18 : 6, 6, next ? 18 : 6, 18, paint);
                    triangle(canvas, next ? 6 : 18, 6, next ? 16 : 8, 12, next ? 6 : 18, 18);
                    break;
                case "heart", "heart-fill":
                    path.moveTo(12, 20);
                    path.cubicTo(10, 18, 3.5f, 13.5f, 3.5f, 9.4f);
                    path.cubicTo(3.5f, 4, 9.4f, 3.4f, 12, 7.3f);
                    path.cubicTo(14.6f, 3.4f, 20.5f, 4, 20.5f, 9.4f);
                    path.cubicTo(20.5f, 13.5f, 14, 18, 12, 20);
                    path.close();
                    if (kind.equals("heart-fill")) paint.setStyle(Paint.Style.FILL);
                    canvas.drawPath(path, paint);
                    break;
                case "note":
                    path.moveTo(10, 17); path.lineTo(10, 7); path.lineTo(18, 5); path.lineTo(18, 15);
                    canvas.drawPath(path, paint);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawOval(5.4f, 15.5f, 10.8f, 20, paint);
                    canvas.drawOval(13.4f, 13.5f, 18.8f, 18, paint);
                    break;
            }
            canvas.restore();
        }

        private final android.graphics.CornerPathEffect triangleRound = new android.graphics.CornerPathEffect(1.8f);

        private void triangle(Canvas canvas, float x1, float y1, float x2, float y2, float x3, float y3) {
            path.moveTo(x1, y1);
            path.lineTo(x2, y2);
            path.lineTo(x3, y3);
            path.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setPathEffect(triangleRound);
            canvas.drawPath(path, paint);
            paint.setPathEffect(null);
        }
    }
}
