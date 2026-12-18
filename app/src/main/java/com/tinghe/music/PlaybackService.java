package com.tinghe.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.VolumeProvider;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

public final class PlaybackService extends Service {
    private static final String PLAYBACK_CHANNEL = "playback_media_v2";
    private static final int NOTIFICATION = 42;
    private static final String ACTION_PREV = "app.shengyu.music.action.PREV";
    private static final String ACTION_TOGGLE = "app.shengyu.music.action.TOGGLE";
    private static final String ACTION_NEXT = "app.shengyu.music.action.NEXT";
    private static final long LOCAL_PREPARE_TIMEOUT_MS = 8_000L;
    private static final long LOCAL_LOSSLESS_PREPARE_TIMEOUT_MS = 10_000L;
    private static final long MEDIA_ACTIONS = PlaybackState.ACTION_PLAY
            | PlaybackState.ACTION_PAUSE
            | PlaybackState.ACTION_PLAY_PAUSE
            | PlaybackState.ACTION_SKIP_TO_PREVIOUS
            | PlaybackState.ACTION_SKIP_TO_NEXT
            | PlaybackState.ACTION_SEEK_TO
            | PlaybackState.ACTION_STOP;
    private static final AudioAttributes AUDIO = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();

    record Snapshot(Catalog.Song song, Catalog.Track track, Renderer.Device output, int state,
                    long position, long duration, int index, int volume, String message, String quality,
                    PlaybackOrder.Mode mode, boolean hasPrevious, boolean hasNext, Bitmap artwork) {}

    final class Link extends Binder {
        PlaybackService service() { return PlaybackService.this; }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final ExecutorService selection = Executors.newSingleThreadExecutor();
    private final ExecutorService sources = Executors.newFixedThreadPool(8);
    private final ExecutorService coverLoader = Executors.newSingleThreadExecutor();
    private final ExecutorService prewarmer = Executors.newSingleThreadExecutor();
    private final PlaybackOrder order = new PlaybackOrder();
    private final Link binder = new Link();
    private final Runnable tick = this::tick;
    private final Runnable sleepTick = this::onSleepTimerExpired;
    private PlayHistoryStore historyStore;
    private TasteProfileStore tasteProfile;
    private Catalog.Song trackedSong;
    private long trackedDuration;
    private long trackedListenMs;
    private long trackedLastTickElapsed;
    private boolean trackedUserSeeked;
    private boolean trackedHadError;
    private boolean roamingEnabled;
    private Catalog.Song roamingAnchor;
    private final java.util.concurrent.atomic.AtomicBoolean roamingLoading = new java.util.concurrent.atomic.AtomicBoolean(false);
    private SharedPreferences sonosVolumePrefs;
    private long sleepDeadlineElapsed;
    private boolean sleepAfterCurrent;
    private int prewarmedRevision = -1;
    private List<Catalog.Song> queue = Collections.emptyList();
    private Catalog.Track firstChoice;
    private Future<?> selectionTask;
    private PlaybackFallback fallback;
    private PlaybackFallback.Session resolution;
    private PlaybackFallback.Hit activeHit;
    private PlaybackFallback.Route notifiedSwitch;
    private Toast switchToast;
    private long lastSwitchToastAt;
    private int index = -1;
    private int state = PlaybackState.STATE_NONE;
    private int volume = -1;
    private long position;
    private long duration;
    private long pendingSeek;
    private long remoteDeadline;
    private long wakeUntil;
    private boolean remoteStarted;
    private long lastRemotePlayingReport;
    private long lastRemotePlayingPosition;
    private int consecutiveRemoteErrors;
    private boolean advancingQueue;
    private boolean foreground;
    private boolean prepared;
    private boolean playWhenReady;
    private boolean focused;
    private boolean resumeOnFocusGain;
    private String message = "";
    private String quality = "";
    private String audioSpec = "";
    private String playingSource = "";
    private EqualizerEngine equalizerEngine;
    private Catalog.Track track;
    private Renderer.Device output;
    private Renderer.Device activeDevice;
    private String activeUri;
    private volatile int revision;
    private MediaPlayer player;
    private ResilientAudioDataSource localDataSource;
    private int sameHitRetries;
    private long lastLocalPosition = -1L;
    private long lastLocalAdvanceAt;
    private CoverRequest coverRequest;
    private Bitmap playerCover;
    private Future<?> coverTask;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private PowerManager.WakeLock castWake;
    private WifiManager.WifiLock wifiLock;
    private AudioTrack castKeepalive;
    private MediaSession mediaSession;
    private VolumeProvider remoteVolumeProvider;
    private NotificationManager notifications;
    private SharedPreferences statePrefs;
    private long lastSavedAt;
    private boolean noisyRegistered;
    private ConnectivityManager connectivity;
    private ConnectivityManager.NetworkCallback networkCallback;
    private boolean resumeOnNetworkRestore;
    private String lastNotifiedSignature = "";
    private String lastMetadataSignature = "";
    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction()) && output == null) {
                pause("音频输出设备已断开");
            }
        }
    };
    private Consumer<Snapshot> listener;
    private AudioRelay relay;
    private Renderer.Device workerDevice;
    private String workerUri;

    private record CoverRequest(Catalog.Track track, Catalog.Track recording) {}

    @Override public void onCreate() {
        super.onCreate();
        fallback = new PlaybackFallback(this, new LxSources(this), sources);
        notifications = getSystemService(NotificationManager.class);
        notifications.cancel(43);
        notifications.deleteNotificationChannel("media_playback_compat");
        notifications.deleteNotificationChannel("media_playback");
        notifications.deleteNotificationChannel("music");
        notifications.deleteNotificationChannel("playback_service");
        notifications.deleteNotificationChannel("playback_media");
        NotificationChannel channel = new NotificationChannel(PLAYBACK_CHANNEL, "媒体播放控制", NotificationManager.IMPORTANCE_DEFAULT);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.enableLights(false);
        channel.setShowBadge(false);
        notifications.createNotificationChannel(channel);

        mediaSession = new MediaSession(this, "ShengyuPlayback");
        mediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        Intent mediaButtonIntent = new Intent(Intent.ACTION_MEDIA_BUTTON, null, this, PlaybackService.class);
        mediaSession.setMediaButtonReceiver(PendingIntent.getService(
                this, 4, mediaButtonIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToPrevious() { step(-1); }
            @Override public void onSkipToNext() { step(1); }
            @Override public void onSeekTo(long pos) { seek(pos); }
            @Override public void onStop() { pause(); }
        }, main);
        mediaSession.setActive(true);

        audio = getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(AUDIO)
                .setWillPauseWhenDucked(false).setOnAudioFocusChangeListener(this::onAudioFocusChange, main).build();
        castWake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Shengyu:Playback");
        castWake.setReferenceCounted(false);
        WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
        if (wifi != null) {
            int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            wifiLock = wifi.createWifiLock(mode, "Shengyu:Stream");
            wifiLock.setReferenceCounted(false);
        }
        IntentFilter noisy = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(noisyReceiver, noisy, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(noisyReceiver, noisy);
        }
        noisyRegistered = true;
        registerNetworkMonitor();
        statePrefs = getSharedPreferences("playback_state", MODE_PRIVATE);
        historyStore = new PlayHistoryStore(getSharedPreferences("play_history", MODE_PRIVATE));
        tasteProfile = new TasteProfileStore(getSharedPreferences(TasteProfileStore.PREFS_NAME, MODE_PRIVATE));
        sonosVolumePrefs = getSharedPreferences("sonos_volume_memory", MODE_PRIVATE);
        equalizerEngine = new EqualizerEngine(this);
        restoreLastSession();
    }

    private void registerNetworkMonitor() {
        connectivity = getSystemService(ConnectivityManager.class);
        if (connectivity == null) return;
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) {
                main.post(() -> handleNetworkRestored());
            }

            @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    main.post(() -> handleNetworkRestored());
                }
            }
        };
        try {
            connectivity.registerDefaultNetworkCallback(networkCallback);
        } catch (Exception ignored) {
            networkCallback = null;
        }
    }

    private boolean isNetworkOnline() {
        if (connectivity == null) return true;
        try {
            Network active = connectivity.getActiveNetwork();
            if (active == null) return false;
            NetworkCapabilities caps = connectivity.getNetworkCapabilities(active);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception ignored) {
            return true;
        }
    }

    private void handleNetworkRestored() {
        if (!resumeOnNetworkRestore || track == null) return;
        resumeOnNetworkRestore = false;
        long resumePos = Math.max(0, position);
        startCurrent(firstChoice, resumePos, true);
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            switch (intent.getAction()) {
                case ACTION_PREV -> step(-1);
                case ACTION_TOGGLE -> toggle();
                case ACTION_NEXT -> step(1);
                default -> {}
            }
        }
        if (track != null || foreground) promote();
        return START_NOT_STICKY;
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        playWhenReady = false;
        resumeOnFocusGain = false;
        resumeOnNetworkRestore = false;
        saveSession(true);
        if (statePrefs != null) {
            statePrefs.edit().putBoolean("wasPlaying", false).apply();
        }
        releasePlayer(false);
        stopCastKeepalive();
        if (castWake.isHeld()) castWake.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        if (foreground) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            foreground = false;
        }
        if (notifications != null) {
            notifications.cancel(NOTIFICATION);
        }
        if (mediaSession != null) {
            mediaSession.setActive(false);
        }
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    void observe(Consumer<Snapshot> callback) {
        listener = callback;
        if (listener != null) listener.accept(snapshot());
    }

    List<Catalog.Song> queue() { return queue; }
    List<Integer> queueOrder() { return order.indices(); }
    String activeRemoteUri() { return activeUri == null ? "" : activeUri; }
    Catalog.Track activeAudioTrack() {
        return activeHit != null && activeHit.media() != null ? activeHit.media().track() : track;
    }
    PlaybackFallback.Health sourceHealth(LxSources.Source source) { return fallback.health(source); }
    PlayHistoryStore history() { return historyStore; }
    TasteProfileStore tasteProfile() { return tasteProfile; }
    boolean isRoaming() { return roamingEnabled; }

    void setRoamingEnabled(boolean enabled) {
        this.roamingEnabled = enabled;
        if (!enabled) this.roamingAnchor = null;
        else maybeTriggerRoamingRefill();
        publish();
    }

    void startRoaming(List<Catalog.Song> initialSongs, Catalog.Song anchorOrNull) {
        if (initialSongs == null || initialSongs.isEmpty()) return;
        flushListenTelemetry(false, false);
        roamingEnabled = true;
        roamingAnchor = anchorOrNull;
        queue = new ArrayList<>(initialSongs);
        index = 0;
        order.reset(queue.size(), index, PlaybackOrder.Mode.SEQUENTIAL);
        fallback.retryUnavailable(queue.get(index).first());
        startCurrent(null, 0, true);
        maybeTriggerRoamingRefill();
    }

    int appendToQueue(List<Catalog.Song> songs, int maxWindowSize) {
        if (songs == null || songs.isEmpty()) return 0;
        if (!(queue instanceof ArrayList)) queue = new ArrayList<>(queue);
        int added = 0;
        for (Catalog.Song s : songs) {
            if (s == null || s.tracks().isEmpty()) continue;
            boolean exists = false;
            for (Catalog.Song existing : queue) {
                if (Catalog.sameSong(existing, s)) { exists = true; break; }
            }
            if (exists) continue;
            int newIdx = queue.size();
            queue.add(s);
            order.onAppend(newIdx);
            added++;
        }
        // Sliding window trim: keep queue bounded to maxWindowSize by trimming oldest played items before current index
        int cap = Math.max(10, maxWindowSize);
        while (queue.size() > cap && index > 0) {
            queue.remove(0);
            order.onRemove(0);
            index--;
        }
        if (added > 0) {
            saveSession(true);
            publish();
        }
        return added;
    }

    private void maybeTriggerRoamingRefill() {
        if (!roamingEnabled || tasteProfile == null) return;
        if (queue.isEmpty() || index < 0) return;
        if (order.remainingAfter(index) > 2) return;
        if (!roamingLoading.compareAndSet(false, true)) return;

        final Catalog.Song anchor = roamingAnchor;
        final java.util.Set<String> exclude = new java.util.HashSet<>();
        for (Catalog.Song s : queue) exclude.add(TasteProfileStore.songKey(s));
        if (historyStore != null) {
            List<Catalog.Song> recent = historyStore.all();
            for (int i = 0; i < Math.min(20, recent.size()); i++) {
                exclude.add(TasteProfileStore.songKey(recent.get(i)));
            }
        }
        prewarmer.execute(() -> {
            try {
                List<RecommendationEngine.RecommendedSong> batch =
                        RecommendationEngine.fetchRoamingBatch(this, tasteProfile, anchor, exclude, 8);
                List<Catalog.Song> toAdd = new ArrayList<>();
                for (RecommendationEngine.RecommendedSong r : batch) toAdd.add(r.song());
                main.post(() -> {
                    roamingLoading.set(false);
                    if (roamingEnabled && !toAdd.isEmpty()) {
                        appendToQueue(toAdd, 60);
                    }
                });
            } catch (Throwable ignored) {
                roamingLoading.set(false);
            }
        });
    }

    private void flushListenTelemetry(boolean manualSkip, boolean repeatOneCompleted) {
        if (trackedSong != null && tasteProfile != null) {
            accumulateListenTick();
            tasteProfile.recordListen(trackedSong, trackedListenMs, trackedDuration,
                    manualSkip, trackedUserSeeked, trackedHadError, repeatOneCompleted);
        }
        trackedSong = null;
        trackedDuration = 0L;
        trackedListenMs = 0L;
        trackedLastTickElapsed = 0L;
        trackedUserSeeked = false;
        trackedHadError = false;
    }

    private void accumulateListenTick() {
        long now = SystemClock.elapsedRealtime();
        if (state == PlaybackState.STATE_PLAYING && trackedLastTickElapsed > 0L) {
            long dt = now - trackedLastTickElapsed;
            if (dt > 0L && dt < 10_000L) trackedListenMs += dt;
        }
        trackedLastTickElapsed = state == PlaybackState.STATE_PLAYING ? now : 0L;
    }
    EqualizerEngine equalizer() { return equalizerEngine; }
    String audioSpec() { return audioSpec; }

    void setSleepTimerMinutes(int minutes) {
        main.removeCallbacks(sleepTick);
        sleepAfterCurrent = false;
        if (minutes <= 0) {
            sleepDeadlineElapsed = 0L;
        } else {
            long delayMs = minutes * 60_000L;
            sleepDeadlineElapsed = SystemClock.elapsedRealtime() + delayMs;
            main.postDelayed(sleepTick, delayMs);
        }
        publish();
    }

    void setSleepAfterCurrentTrack() {
        main.removeCallbacks(sleepTick);
        sleepDeadlineElapsed = 0L;
        sleepAfterCurrent = true;
        publish();
    }

    void cancelSleepTimer() {
        main.removeCallbacks(sleepTick);
        sleepDeadlineElapsed = 0L;
        sleepAfterCurrent = false;
        publish();
    }

    long sleepRemainingMs() {
        if (sleepDeadlineElapsed <= 0L) return 0L;
        return Math.max(0L, sleepDeadlineElapsed - SystemClock.elapsedRealtime());
    }

    boolean sleepAfterCurrent() { return sleepAfterCurrent; }

    private void onSleepTimerExpired() {
        sleepDeadlineElapsed = 0L;
        sleepAfterCurrent = false;
        playWhenReady = false;
        main.removeCallbacks(tick);
        if (output != null) {
            revision++;
            activeDevice = null;
            activeUri = null;
            network.execute(() -> closeRemote(true));
            setState(PlaybackState.STATE_STOPPED, "定时关闭已到，已停止播放");
        } else if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
            pause("定时关闭已到，已暂停播放");
        } else {
            publish();
        }
    }

    int rememberedVolume(Renderer.Device device) {
        if (device == null || sonosVolumePrefs == null) return -1;
        return sonosVolumePrefs.getInt(sonosVolumeKey(device), -1);
    }

    private void rememberVolume(Renderer.Device device, int vol) {
        if (device == null || vol < 0 || sonosVolumePrefs == null) return;
        sonosVolumePrefs.edit().putInt(sonosVolumeKey(device), vol).apply();
    }

    private static String sonosVolumeKey(Renderer.Device device) {
        return "vol:" + (device.id() != null && !device.id().isEmpty() ? device.id() : device.transport().toString());
    }

    String replacementSource(Catalog.Song song) {
        if (resolution == null || playingSource.isEmpty()) return "";
        String ref = LxSources.upstream(resolution.original);
        return song.tracks().stream().anyMatch(item -> LxSources.upstream(item).equals(ref)) ? playingSource : "";
    }

    boolean selectableAt(int index) {
        return index >= 0 && index < queue.size()
                && queue.get(index).tracks().stream().anyMatch(Catalog.Track::hasPlaybackReference);
    }

    private boolean playableAt(int index) {
        if (!selectableAt(index)) return false;
        Catalog.Track track = queue.get(index).first();
        return !fallback.unavailable(track) && (!track.blocksDirectPlayback() || fallback.canRecover(track));
    }

    private int adjacentPlayable(int direction) {
        return order.adjacent(index, direction, this::playableAt);
    }

    void play(List<Catalog.Song> songs, int selected, PlaybackOrder.Mode mode) {
        if (selected < 0 || selected >= songs.size()) return;
        flushListenTelemetry(false, false);
        roamingEnabled = false;
        roamingAnchor = null;
        queue = new ArrayList<>(songs);
        index = selected;
        order.reset(queue.size(), index, mode);
        fallback.retryUnavailable(queue.get(index).first());
        startCurrent(null, 0, true);
    }

    void chooseSource(Catalog.Track preferred) {
        if (index < 0 || index >= queue.size() || preferred == null || !preferred.hasPlaybackReference()) return;
        Catalog.Song currentSong = queue.get(index);
        List<Catalog.Track> updated = new ArrayList<>();
        updated.add(preferred);
        for (Catalog.Track t : currentSong.tracks()) {
            if (!t.audio().equals(preferred.audio())) updated.add(t);
        }
        queue.set(index, new Catalog.Song(updated));
        fallback.retryUnavailable(preferred);
        long resumeAt = (state == PlaybackState.STATE_ERROR || state == PlaybackState.STATE_STOPPED) ? 0 : position;
        startCurrent(preferred, resumeAt, true);
    }

    void changeMode(PlaybackOrder.Mode mode) {
        if (mode != order.mode()) order.reset(queue.size(), index, mode);
        publish();
    }

    void jumpTo(int selected) {
        if (selectableAt(selected)) {
            flushListenTelemetry(selected != index, false);
            index = selected;
            fallback.retryUnavailable(queue.get(index).first());
            startCurrent(null, 0, true);
        }
    }

    boolean enqueueNext(Catalog.Song song) {
        if (song == null || song.tracks().isEmpty()) return false;
        if (queue.isEmpty() || index < 0 || index >= queue.size()) {
            play(Collections.singletonList(song), 0, order.mode());
            return true;
        }
        if (!(queue instanceof ArrayList)) {
            queue = new ArrayList<>(queue);
        }
        for (int i = 0; i < queue.size(); i++) {
            if (Catalog.sameSong(queue.get(i), song)) {
                if (i == index) return false;
                order.onMoveNext(index, i);
                saveSession(true);
                publish();
                return true;
            }
        }
        int insertPos = Math.min(queue.size(), index + 1);
        queue.add(insertPos, song);
        order.onInsertAfter(index, insertPos);
        saveSession(true);
        publish();
        return true;
    }

    boolean moveQueueItemNext(int queueIndex) {
        if (queueIndex < 0 || queueIndex >= queue.size() || index < 0 || queueIndex == index) return false;
        order.onMoveNext(index, queueIndex);
        saveSession(true);
        publish();
        return true;
    }

    boolean removeFromQueue(int queueIndex) {
        if (queueIndex < 0 || queueIndex >= queue.size()) return false;
        if (queue.size() <= 1) {
            clearQueue();
            return true;
        }
        if (!(queue instanceof ArrayList)) {
            queue = new ArrayList<>(queue);
        }
        if (queueIndex == index) {
            int nextIdx = adjacentPlayable(1);
            if (nextIdx < 0) nextIdx = adjacentPlayable(-1);
            queue.remove(queueIndex);
            order.onRemove(queueIndex);
            if (nextIdx > queueIndex) nextIdx--;
            if (nextIdx >= 0 && nextIdx < queue.size()) {
                index = nextIdx;
                startCurrent(null, 0, playWhenReady);
            } else {
                clearQueue();
            }
            return true;
        }
        queue.remove(queueIndex);
        order.onRemove(queueIndex);
        if (queueIndex < index) index--;
        saveSession(true);
        publish();
        return true;
    }

    void clearQueue() {
        revision++;
        if (selectionTask != null) selectionTask.cancel(true);
        main.removeCallbacks(tick);
        playWhenReady = false;
        resumeOnFocusGain = false;
        resumeOnNetworkRestore = false;
        releasePlayer(false);
        activeDevice = null;
        activeUri = null;
        activeHit = null;
        resolution = null;
        firstChoice = null;
        track = null;
        playingSource = "";
        quality = "";
        audioSpec = "";
        position = 0L;
        duration = 0L;
        index = -1;
        queue = new ArrayList<>();
        order.clear();
        if (output != null) network.execute(() -> closeRemote(true));
        saveSession(true);
        setState(PlaybackState.STATE_NONE, "");
    }

    void chooseOutput(Renderer.Device device) {
        if (output == null ? device == null : output.equals(device)) return;
        output = device;
        volume = -1;
        updateMediaSessionVolumeRouting();
        if (track == null) {
            publish();
            if (device != null) readIdleVolume(device);
            return;
        }
        boolean playing = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING;
        long resumeAt = state == PlaybackState.STATE_ERROR || state == PlaybackState.STATE_STOPPED ? 0 : position;
        startCurrent(firstChoice, resumeAt, playing || device != null);
    }

    private void readIdleVolume(Renderer.Device device) {
        int currentRevision = revision;
        network.execute(() -> {
            try {
                int reported = Renderer.volume(device);
                main.post(() -> {
                    if (currentRevision != revision || !device.equals(output)) return;
                    volume = reported;
                    publish();
                });
            } catch (Exception unavailable) {
                // Some renderers support playback without exposing volume control.
            }
        });
    }

    void step(int direction) {
        if (direction < 0 && position > 3_000 && state != PlaybackState.STATE_ERROR) {
            seek(0);
            return;
        }
        jumpTo(adjacentPlayable(direction));
    }

    void toggle() {
        if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING && playWhenReady) pause();
        else resume();
    }

    private void resume() {
        if (track == null) return;
        resumeOnFocusGain = false;
        if (state == PlaybackState.STATE_ERROR || state == PlaybackState.STATE_STOPPED) {
            fallback.retryUnavailable(firstChoice == null ? queue.get(index).first() : firstChoice);
            startCurrent(firstChoice, 0, true);
            return;
        }
        if (state == PlaybackState.STATE_PLAYING) return;
        playWhenReady = true;
        promote();
        if (output != null && activeDevice != null) {
            remoteAction(device -> Renderer.play(device), "无法继续投放");
            setState(PlaybackState.STATE_BUFFERING, "");
            remoteDeadline = SystemClock.elapsedRealtime() + 15_000;
            schedule(250);
        } else if (player != null && prepared) {
            startLocal();
        } else {
            startCurrent(firstChoice, position, true);
        }
    }

    private void pause() {
        pause("");
    }

    private void pause(String reason) {
        resumeOnFocusGain = false;
        resumeOnNetworkRestore = false;
        playWhenReady = false;
        if (track == null) return;
        if (output != null && activeDevice != null) {
            remoteAction(device -> Renderer.pause(device), "无法暂停投放");
        } else if (player != null && prepared) {
            if (player.isPlaying()) {
                player.pause();
                position = player.getCurrentPosition();
            }
            releaseFocus();
        }
        saveSession(true);
        setState(PlaybackState.STATE_PAUSED, reason);
    }

    private void onAudioFocusChange(int change) {
        if (!focused || output != null) return;
        switch (change) {
            case AudioManager.AUDIOFOCUS_GAIN:
                if (resumeOnFocusGain && playWhenReady && player != null && prepared) startLocal();
                resumeOnFocusGain = false;
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                if (playWhenReady && player != null && prepared && player.isPlaying()) {
                    resumeOnFocusGain = true;
                    player.pause();
                    position = player.getCurrentPosition();
                    main.removeCallbacks(tick);
                    setState(PlaybackState.STATE_PAUSED, "音频焦点暂时被占用");
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS:
                pause("音频焦点被其他应用占用");
                break;
            default:
                // Short notifications can lower volume through Android's automatic ducking.
                break;
        }
    }

    void seek(long target) {
        if (track == null) return;
        trackedUserSeeked = true;
        long clamped = Math.max(0, duration > 0 ? Math.min(target, duration) : target);
        if (output != null && activeDevice != null) {
            lastRemotePlayingPosition = clamped;
            lastRemotePlayingReport = SystemClock.elapsedRealtime();
            remoteAction(device -> Renderer.seek(device, clamped), "此音源无法拖动进度");
        } else if (player != null && prepared) {
            player.seekTo(clamped, MediaPlayer.SEEK_CLOSEST);
        } else {
            pendingSeek = clamped;
        }
        position = clamped;
        saveSession(true);
        syncPlaybackStateOnly();
        publishProgressOnly();
    }

    void adjustRemoteVolume(int delta) {
        if (output == null) return;
        int base = volume >= 0 ? volume : 30;
        int target = Math.max(0, Math.min(100, base + delta));
        volume = target;
        if (remoteVolumeProvider != null) remoteVolumeProvider.setCurrentVolume(target);
        publish();
        changeVolume(target);
    }

    private void updateMediaSessionVolumeRouting() {
        if (mediaSession == null) return;
        if (output == null) {
            remoteVolumeProvider = null;
            mediaSession.setPlaybackToLocal(AUDIO);
        } else {
            int initial = volume >= 0 ? volume : 30;
            remoteVolumeProvider = new VolumeProvider(VolumeProvider.VOLUME_CONTROL_ABSOLUTE, 100, initial) {
                @Override public void onSetVolumeTo(int target) {
                    main.post(() -> {
                        int clamped = Math.max(0, Math.min(100, target));
                        volume = clamped;
                        setCurrentVolume(clamped);
                        publish();
                        changeVolume(clamped);
                    });
                }

                @Override public void onAdjustVolume(int direction) {
                    main.post(() -> {
                        if (direction > 0) adjustRemoteVolume(4);
                        else if (direction < 0) adjustRemoteVolume(-4);
                    });
                }
            };
            mediaSession.setPlaybackToRemote(remoteVolumeProvider);
        }
    }

    void changeVolume(int value) {
        Renderer.Device selected = output;
        if (selected == null) return;
        int currentRevision = revision;
        network.execute(() -> {
            try {
                Renderer.volume(selected, value);
                main.post(() -> {
                    if (revision == currentRevision && selected.equals(output)) {
                        volume = value;
                        rememberVolume(selected, value);
                        if (remoteVolumeProvider != null) remoteVolumeProvider.setCurrentVolume(value);
                        publish();
                    }
                });
            } catch (Exception failure) {
                main.post(() -> commandError(currentRevision, "无法调整音响音量"));
            }
        });
    }

    private void startCurrent(Catalog.Track preferred, long from, boolean play) {
        startCurrent(preferred, from, play, false);
    }

    private void startCurrent(Catalog.Track preferred, long from, boolean play, boolean advancing) {
        resumeOnNetworkRestore = false;
        sameHitRetries = 0;
        advancingQueue = advancing;
        Catalog.Song song = queue.get(index);
        trackedSong = song;
        trackedDuration = song.first().duration();
        trackedListenMs = 0L;
        trackedLastTickElapsed = 0L;
        trackedUserSeeked = false;
        trackedHadError = false;
        Catalog.Track original = preferred == null ? SourcePreferences.preferredTrack(this, song) : preferred;
        notifiedSwitch = null;
        firstChoice = preferred;
        track = original;
        playWhenReady = play;
        pendingSeek = from;
        boolean allowCrossPlatform = preferred == null;
        resolution = fallback.session(original,
                QualityPreferences.resolveQuality(this, output != null && output.sonos()),
                allowCrossPlatform, song.tracks());
        saveSession(true);
        select("");
    }

    private void select(String statusDetail) {
        int currentRevision = ++revision;
        if (selectionTask != null) selectionTask.cancel(true);
        main.removeCallbacks(tick);
        releasePlayer(output == null && playWhenReady);
        activeDevice = null;
        activeUri = null;
        activeHit = null;
        playingSource = "";
        position = pendingSeek;
        duration = track.duration();
        quality = "";
        setState(PlaybackState.STATE_BUFFERING, statusDetail);
        promote();
        if (output == null) network.execute(() -> closeRemote(true));
        PlaybackFallback.Session session = resolution;
        selectionTask = selection.submit(() -> {
            PlaybackFallback.Hit result;
            try {
                result = fallback.select(session);
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                return;
            }
            main.post(() -> {
                if (currentRevision != revision) return;
                if (result != null) {
                    attempt(result);
                    return;
                }
                fallback.rememberUnavailable(session);
                int next = adjacentPlayable(1);
                if (advancingQueue && playWhenReady && next >= 0 && order.mode() != PlaybackOrder.Mode.REPEAT_ONE) {
                    index = next;
                    startCurrent(null, 0, true, true);
                } else {
                    failPlayback("暂无可用音源");
                }
            });
        });
    }

    private void attempt(PlaybackFallback.Hit hit) {
        int currentRevision = ++revision;
        activeHit = hit;
        remoteStarted = false;
        lastRemotePlayingReport = 0;
        lastRemotePlayingPosition = 0;
        consecutiveRemoteErrors = 0;
        Catalog.Media media = hit.media();
        Catalog.Track original = resolution.original;
        Catalog.Track target = media.track();
        track = new Catalog.Track(original.title(), original.artist(), original.source(), original.audio(),
                original.type(), original.artwork().isEmpty() ? target.artwork() : original.artwork(),
                original.duration(), original.sourceDetails());
        quality = media.label();
        audioSpec = formatAudioSpec(media, 0, 0);
        position = pendingSeek;
        duration = track.duration();
        setState(PlaybackState.STATE_BUFFERING, "");
        long prepareTimeout = media.lossless() ? LOCAL_LOSSLESS_PREPARE_TIMEOUT_MS : LOCAL_PREPARE_TIMEOUT_MS;
        main.postDelayed(() -> {
            if (currentRevision == revision && output == null && !prepared) fallback();
        }, prepareTimeout);
        if (output == null) local(currentRevision, media);
        else cast(currentRevision, output, new Catalog.Media(track, media.address(), media.type(), media.rate(), media.flac()));
    }

    private void confirmSource(boolean playing) {
        fallback.succeeded(resolution, activeHit);
        playingSource = fallback.sourceName(resolution, activeHit);
        if (playing && historyStore != null && index >= 0 && index < queue.size()) {
            historyStore.record(queue.get(index));
            trackedLastTickElapsed = SystemClock.elapsedRealtime();
            if (duration > 0) trackedDuration = duration;
            maybeTriggerRoamingRefill();
        }
        String platform = fallback.switchedPlatform(activeHit);
        if (playing && !platform.isEmpty() && !activeHit.route().equals(notifiedSwitch)) {
            notifiedSwitch = activeHit.route();
            long nowElapsed = SystemClock.elapsedRealtime();
            if (lastSwitchToastAt == 0L || nowElapsed - lastSwitchToastAt >= 10_000L) {
                lastSwitchToastAt = nowElapsed;
                if (switchToast != null) switchToast.cancel();
                switchToast = Toast.makeText(this, getString(R.string.cross_platform_switched, platform), Toast.LENGTH_SHORT);
                switchToast.show();
            }
        }
    }

    private void local(int currentRevision, Catalog.Media media) {
        String cacheKey = resolution == null ? "" : AudioDiskCache.key(resolution.original, resolution.quality);
        sources.execute(() -> {
            java.io.File cachedFile = AudioDiskCache.lookup(this, cacheKey);
            if (cachedFile != null) {
                main.post(() -> {
                    if (currentRevision != revision || output != null) return;
                    attachLocalPlayer(currentRevision, media, null, cachedFile);
                });
                return;
            }
            ResilientAudioDataSource probed = null;
            try {
                probed = ResilientAudioDataSource.open(media.address());
            } catch (Exception ignored) {
                // Fall back to direct MediaPlayer Uri streaming if Range probe fails.
            }
            ResilientAudioDataSource dataSource = probed;
            main.post(() -> {
                if (currentRevision != revision || output != null) {
                    if (dataSource != null) dataSource.close();
                    return;
                }
                attachLocalPlayer(currentRevision, media, dataSource, null);
            });
        });
    }

    private void attachLocalPlayer(int currentRevision, Catalog.Media media, ResilientAudioDataSource dataSource,
                                   java.io.File cachedFile) {
        MediaPlayer next = new MediaPlayer();
        player = next;
        localDataSource = dataSource;
        try {
            next.setAudioAttributes(AUDIO);
            next.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            if (equalizerEngine != null) {
                equalizerEngine.attach(next.getAudioSessionId());
            }
            if (cachedFile != null) {
                probeAudioSpecAsync(currentRevision, media, cachedFile);
            }
            next.setOnInfoListener((mp, what, extra) -> {
                if (currentRevision != revision || player != mp) return false;
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START || what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                    lastLocalAdvanceAt = SystemClock.elapsedRealtime();
                }
                return false;
            });
            next.setOnPreparedListener(ready -> {
                if (currentRevision != revision || player != ready) return;
                long actual = Math.max(0, ready.getDuration());
                try { MediaProbe.verifyDuration(resolution.original.duration(), actual); }
                catch (Catalog.Restricted preview) { fallback(); return; }
                prepared = true;
                duration = actual;
                if (pendingSeek > 0) ready.seekTo(duration > 0 ? Math.min(pendingSeek, duration) : pendingSeek,
                        MediaPlayer.SEEK_CLOSEST);
                pendingSeek = 0;
                if (playWhenReady) startLocal();
                else {
                    confirmSource(false);
                    setState(PlaybackState.STATE_PAUSED, "");
                }
            });
            next.setOnErrorListener((failed, what, extra) -> {
                if (currentRevision == revision && player == failed) {
                    if (prepared && position > 1_000L && sameHitRetries < 2) {
                        recoverLocalMidSong();
                    } else {
                        fallback();
                    }
                }
                return true;
            });
            next.setOnCompletionListener(finished -> {
                if (currentRevision == revision && player == finished && playWhenReady) {
                    if (duration > 30_000L && position < duration - 8_000L && sameHitRetries < 2) {
                        recoverLocalMidSong();
                    } else {
                        completed();
                    }
                }
            });
            if (cachedFile != null) {
                next.setDataSource(cachedFile.getAbsolutePath());
            } else if (dataSource != null) {
                next.setDataSource(dataSource);
            } else {
                next.setDataSource(this, android.net.Uri.parse(media.address()),
                        Collections.singletonMap("User-Agent", Catalog.AUDIO_USER_AGENT));
            }
            next.prepareAsync();
        } catch (Exception unavailable) {
            if (dataSource != null) {
                dataSource.close();
                if (localDataSource == dataSource) localDataSource = null;
            }
            fallback();
        }
    }

    private void recoverLocalMidSong() {
        if (output != null || activeHit == null || resolution == null) {
            fallback();
            return;
        }
        sameHitRetries++;
        pendingSeek = Math.max(0, position);
        main.removeCallbacks(tick);
        if (sameHitRetries == 1) {
            releasePlayer(true);
            attempt(activeHit);
        } else {
            Catalog.Track original = resolution.original;
            resolution = fallback.session(original, Catalog.Quality.BEST);
            select("连接波动，正在自动续播…");
        }
    }

    private void startLocal() {
        if (!focused) focused = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        if (!focused) {
            setState(PlaybackState.STATE_PAUSED, "手机当前无法获取音频焦点");
            return;
        }
        try { player.start(); }
        catch (IllegalStateException stopped) {
            fallback();
            return;
        }
        lastLocalPosition = position;
        lastLocalAdvanceAt = SystemClock.elapsedRealtime();
        confirmSource(true);
        if (resolution != null && activeHit != null && activeHit.media() != null) {
            AudioDiskCache.cacheAsync(this, AudioDiskCache.key(resolution.original, resolution.quality),
                    activeHit.media().address());
        }
        setState(PlaybackState.STATE_PLAYING, "");
        schedule(400);
    }

    private void cast(int currentRevision, Renderer.Device selected, Catalog.Media media) {
        network.execute(() -> {
            if (currentRevision != revision) return;
            Catalog.Track resolved = media.forRelay();
            try {
                Renderer.Device controller = Renderer.coordinator(selected);
                if (relay == null || !controller.equals(workerDevice)) {
                    closeRemote(true);
                    relay = new AudioRelay(controller);
                    workerDevice = controller;
                }
                String address = relay.serve(resolved);
                if (currentRevision != revision) return;
                workerUri = address;
                Renderer.load(controller, resolved, address);
                int reportedVolume;
                try { reportedVolume = Renderer.volume(selected); }
                catch (Exception unavailable) { reportedVolume = -1; }
                int readyVolume = reportedVolume;
                main.post(() -> {
                    if (currentRevision != revision) return;
                    activeDevice = controller;
                    activeUri = address;
                    volume = readyVolume;
                    if (readyVolume >= 0) rememberVolume(selected, readyVolume);
                    if (remoteVolumeProvider != null && readyVolume >= 0) remoteVolumeProvider.setCurrentVolume(readyVolume);
                    remoteDeadline = SystemClock.elapsedRealtime() + 15_000;
                    if (!playWhenReady) remoteAction(Renderer::pause, "无法暂停投放");
                    schedule(200);
                    publish();
                });
            } catch (Exception unavailable) {
                main.post(() -> {
                    if (currentRevision == revision) fallback();
                });
            }
        });
    }

    private interface Command { void send(Renderer.Device device) throws Exception; }

    private void remoteAction(Command command, String failureMessage) {
        int currentRevision = revision;
        Renderer.Device device = activeDevice;
        if (device == null) return;
        network.execute(() -> {
            if (currentRevision != revision) return;
            try { command.send(device); }
            catch (Exception failed) { main.post(() -> commandError(currentRevision, failureMessage)); }
        });
    }

    private void commandError(int currentRevision, String failure) {
        if (currentRevision != revision) return;
        message = failure;
        publish();
    }

    private void tick() {
        accumulateListenTick();
        if (activeDevice != null) {
            syncWakeLocks(state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING);
            int currentRevision = revision;
            Renderer.Device device = activeDevice;
            network.execute(() -> {
                if (currentRevision != revision) return;
                try {
                    Renderer.State status = Renderer.state(device);
                    String relayError = relay == null ? null : relay.error();
                    main.post(() -> reportRemote(currentRevision, status, relayError));
                } catch (Exception disconnected) {
                    main.post(() -> {
                        if (currentRevision != revision) return;
                        consecutiveRemoteErrors++;
                        if (SystemClock.elapsedRealtime() > remoteDeadline && (!remoteStarted || consecutiveRemoteErrors >= 3)) {
                            recoverOrFallbackRemote();
                        } else {
                            schedule(1_300);
                        }
                    });
                }
            });
        } else if (player != null && prepared && playWhenReady && state == PlaybackState.STATE_PLAYING) {
            long nowMs = SystemClock.elapsedRealtime();
            if (player.isPlaying()) {
                long currentPos = player.getCurrentPosition();
                if (currentPos != lastLocalPosition) {
                    lastLocalPosition = currentPos;
                    lastLocalAdvanceAt = nowMs;
                    if (currentPos > 5_000L && sameHitRetries > 0) sameHitRetries = 0;
                }
                position = currentPos;
                syncWakeLocks(true);
                saveSession(false);
                publishProgressOnly();
                maybePrewarmNext();
                if (nowMs - lastLocalAdvanceAt > 8_000L) {
                    recoverLocalMidSong();
                    return;
                }
                schedule(500);
            } else if (nowMs - lastLocalAdvanceAt > 4_000L) {
                recoverLocalMidSong();
            } else {
                syncWakeLocks(true);
                schedule(500);
            }
        }
    }

    private void reportRemote(int currentRevision, Renderer.State remote, String relayError) {
        if (currentRevision != revision) return;
        consecutiveRemoteErrors = 0;
        long time = SystemClock.elapsedRealtime();
        boolean ours = activeUri.equals(remote.uri());
        boolean playing = remote.transport().equals("PLAYING");
        boolean paused = remote.transport().equals("PAUSED_PLAYBACK");
        boolean stopped = remote.transport().equals("STOPPED") || remote.transport().equals("NO_MEDIA_PRESENT");
        if (relayError != null && (!remoteStarted || stopped)) {
            recoverOrFallbackRemote();
            return;
        }
        boolean resetAtPause = paused && remote.position() == 0 && lastRemotePlayingPosition > 0;
        if (remoteStarted && (ours || remote.uri().isEmpty()) && (stopped || resetAtPause)
                && RemoteCompletion.finished(duration, lastRemotePlayingPosition, lastRemotePlayingReport,
                time, remote.position(), playWhenReady && state == PlaybackState.STATE_PLAYING)) {
            completed();
            return;
        }
        if (ours && (playing || paused)) {
            boolean firstReport = !remoteStarted;
            try { MediaProbe.verifyDuration(resolution.original.duration(), remote.duration()); }
            catch (Catalog.Restricted preview) { fallback(); return; }
            remoteStarted = true;
            remoteDeadline = time + 30_000;
            position = remote.position();
            // The two UPnP replies can straddle the end of the track.
            if (playing && (position > 0 || lastRemotePlayingReport == 0)) {
                lastRemotePlayingPosition = position;
                lastRemotePlayingReport = time;
                if (position > 5_000L && sameHitRetries > 0) sameHitRetries = 0;
            }
            if (remote.duration() > 0) duration = remote.duration();
            if (firstReport && pendingSeek > 0) {
                long resumeAt = pendingSeek;
                remoteAction(device -> Renderer.seek(device, resumeAt), "此音源无法恢复进度");
                pendingSeek = 0;
            }
            playWhenReady = playing;
            if (firstReport || playing && state != PlaybackState.STATE_PLAYING) confirmSource(playing);
            setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, "");
        } else if (remoteStarted && stopped && (ours || remote.uri().isEmpty())) {
            long lastPos = Math.max(position, lastRemotePlayingPosition);
            boolean unexpectedMidSong = playWhenReady && state == PlaybackState.STATE_PLAYING
                    && (duration <= 0 || lastPos < duration - 12_000L);
            if (unexpectedMidSong && sameHitRetries < 2) {
                recoverOrFallbackRemote();
                return;
            }
            playWhenReady = false;
            setState(PlaybackState.STATE_STOPPED, unexpectedMidSong ? "音响连接中断，点播放继续" : "");
            return;
        } else if (remoteStarted && !ours && !remote.uri().isEmpty()) {
            setState(PlaybackState.STATE_STOPPED, "音响已切换到其他内容");
            return;
        } else if (!remoteStarted && time > remoteDeadline) {
            fallback();
            return;
        } else if (remoteStarted && time > remoteDeadline) {
            recoverOrFallbackRemote();
            return;
        }
        schedule(state == PlaybackState.STATE_PAUSED ? 2_200 : 900);
    }

    private void recoverOrFallbackRemote() {
        if (output == null || !remoteStarted || activeHit == null || resolution == null || sameHitRetries >= 2) {
            fallback();
            return;
        }
        sameHitRetries++;
        pendingSeek = Math.max(0, Math.max(position, lastRemotePlayingPosition));
        main.removeCallbacks(tick);
        if (sameHitRetries == 1) {
            attempt(activeHit);
        } else {
            Catalog.Track original = resolution.original;
            resolution = fallback.session(original, output.sonos() ? Catalog.Quality.SONOS : Catalog.Quality.BEST, firstChoice == null);
            select("投放连接波动，正在自动续播…");
        }
    }

    private void completed() {
        int next = order.afterCompletion(index, this::playableAt);
        flushListenTelemetry(false, next == index);
        if (sleepAfterCurrent) {
            sleepAfterCurrent = false;
            sleepDeadlineElapsed = 0L;
            playWhenReady = false;
            position = duration;
            main.removeCallbacks(tick);
            if (output != null) {
                revision++;
                activeDevice = null;
                activeUri = null;
                network.execute(() -> closeRemote(true));
            }
            setState(PlaybackState.STATE_STOPPED, "定时关闭：本曲已播完");
            return;
        }
        if (next == index) {
            startCurrent(firstChoice, 0, true);
        } else if (next >= 0) {
            index = next;
            startCurrent(null, 0, true, true);
        } else {
            position = duration;
            playWhenReady = false;
            setState(PlaybackState.STATE_STOPPED, "");
        }
    }

    private void fallback() {
        if (activeHit == null) return;
        fallback.failed(resolution, activeHit);
        pendingSeek = position;
        select(resolution != null && resolution.allowCrossPlatform ? "原音源不可用，正在自动换源…" : "当前音源不可用，正在重试…");
    }

    private void failPlayback(String detail) {
        trackedHadError = true;
        boolean shouldWaitNetwork = playWhenReady && !isNetworkOnline();
        revision++;
        main.removeCallbacks(tick);
        releasePlayer();
        playWhenReady = false;
        activeDevice = null;
        activeUri = null;
        quality = "";
        network.execute(() -> closeRemote(true));
        if (shouldWaitNetwork) {
            resumeOnNetworkRestore = true;
            setState(PlaybackState.STATE_ERROR, "网络已断开，恢复网络后将自动续播");
        } else {
            setState(PlaybackState.STATE_ERROR, detail);
        }
    }

    private void maybePrewarmNext() {
        if (prewarmedRevision == revision || duration <= 20_000L || position < duration - 15_000L) return;
        int nextIdx = order.afterCompletion(index, this::playableAt);
        if (nextIdx < 0 || nextIdx == index || nextIdx >= queue.size()) return;
        prewarmedRevision = revision;
        Catalog.Track nextTrack = queue.get(nextIdx).first();
        Catalog.Quality nextQuality = QualityPreferences.resolveQuality(this, output != null && output.sonos());
        prewarmer.execute(() -> {
            fallback.prewarm(nextTrack, nextQuality);
            Lyrics.fetch(nextTrack);
        });
    }

    private void schedule(long delay) {
        main.removeCallbacks(tick);
        main.postDelayed(tick, delay);
    }

    private void releasePlayer() {
        releasePlayer(false);
    }

    private void releasePlayer(boolean keepFocus) {
        prepared = false;
        if (equalizerEngine != null) {
            equalizerEngine.release();
        }
        if (player != null) {
            player.release();
            player = null;
        }
        if (localDataSource != null) {
            localDataSource.close();
            localDataSource = null;
        }
        if (!keepFocus) releaseFocus();
    }

    private void probeAudioSpecAsync(int currentRevision, Catalog.Media media, java.io.File file) {
        sources.execute(() -> {
            android.media.MediaExtractor extractor = new android.media.MediaExtractor();
            try {
                extractor.setDataSource(file.getAbsolutePath());
                for (int i = 0; i < extractor.getTrackCount(); i++) {
                    android.media.MediaFormat fmt = extractor.getTrackFormat(i);
                    String mime = fmt.getString(android.media.MediaFormat.KEY_MIME);
                    if (mime != null && mime.startsWith("audio/")) {
                        int sr = fmt.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE)
                                ? fmt.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE) : 0;
                        int br = fmt.containsKey(android.media.MediaFormat.KEY_BIT_RATE)
                                ? fmt.getInteger(android.media.MediaFormat.KEY_BIT_RATE) / 1000 : 0;
                        if (br <= 0 && duration > 0 && file.length() > 0) {
                            br = (int) Math.round((file.length() * 8.0) / Math.max(1.0, duration));
                        }
                        String spec = formatAudioSpec(media, sr, br);
                        main.post(() -> {
                            if (currentRevision == revision && !spec.isEmpty()) {
                                audioSpec = spec;
                                publish();
                            }
                        });
                        break;
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                try { extractor.release(); } catch (Throwable ignored) {}
            }
        });
    }

    static String formatAudioSpec(Catalog.Media media, int probedSampleRate, int probedKbps) {
        if (media == null) return "";
        FlacInfo flac = media.flac();
        String codec;
        if (media.lossless() || flac != null) codec = "FLAC";
        else if (media.type() != null && media.type().contains("mp4")) codec = "AAC";
        else if (media.type() != null && media.type().contains("ogg")) codec = "OGG";
        else codec = "MP3";

        int sr = flac != null ? flac.sampleRate() : probedSampleRate;
        int bitDepth = flac != null ? flac.bitDepth() : 0;
        int kbps = probedKbps > 0 ? probedKbps : media.rate();

        StringBuilder sb = new StringBuilder(codec);
        if (sr > 0) {
            String hz = java.math.BigDecimal.valueOf(sr, 3).stripTrailingZeros().toPlainString();
            sb.append(" · ").append(hz).append(" kHz");
        }
        if (bitDepth > 0) {
            sb.append(" · ").append(bitDepth).append("-bit");
        }
        if (kbps > 0) {
            sb.append(" · ").append(kbps).append(" kbps");
        }
        return sb.toString();
    }

    private void releaseFocus() {
        resumeOnFocusGain = false;
        if (focused) {
            audio.abandonAudioFocusRequest(focus);
            focused = false;
        }
    }

    private void closeRemote(boolean stopFirst) {
        if (stopFirst && workerDevice != null && workerUri != null) {
            try {
                if (workerUri.equals(Renderer.state(workerDevice).uri())) Renderer.stop(workerDevice);
            } catch (Exception ignored) {}
        }
        if (relay != null) relay.close();
        relay = null;
        workerDevice = null;
        workerUri = null;
    }

    private void syncWakeLocks(boolean activeAudio) {
        long time = SystemClock.elapsedRealtime();
        if (activeAudio && (!castWake.isHeld() || time > wakeUntil - 60_000L)) {
            castWake.acquire(300_000L);
            wakeUntil = time + 300_000L;
        }
        if (!activeAudio && castWake.isHeld()) {
            castWake.release();
            wakeUntil = 0;
        }
        if (wifiLock != null) {
            if (activeAudio && !wifiLock.isHeld()) wifiLock.acquire();
            else if (!activeAudio && wifiLock.isHeld()) wifiLock.release();
        }
        // Keep local USAGE_MEDIA AudioTrack inactive during remote casting so Android/HarmonyOS
        // routes background & lockscreen hardware volume keys to MediaSession's remote VolumeProvider.
        stopCastKeepalive();
    }

    private void startCastKeepalive() {
        if (castKeepalive != null) return;
        try {
            int sampleRate = 8_000;
            int frameCount = sampleRate;
            byte[] silence = new byte[frameCount * 2];
            AudioTrack keepalive = new AudioTrack.Builder()
                    .setAudioAttributes(AUDIO)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(silence.length)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build();
            keepalive.write(silence, 0, silence.length);
            keepalive.setLoopPoints(0, frameCount, -1);
            keepalive.setVolume(0f);
            keepalive.play();
            castKeepalive = keepalive;
        } catch (Exception ignored) {
            stopCastKeepalive();
        }
    }

    private void stopCastKeepalive() {
        if (castKeepalive == null) return;
        try {
            castKeepalive.stop();
        } catch (Exception ignored) {}
        try {
            castKeepalive.release();
        } catch (Exception ignored) {}
        castKeepalive = null;
    }

    private void setState(int next, String detail) {
        state = next;
        message = detail;
        boolean activeAudio = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING;
        syncWakeLocks(activeAudio);
        publish();
        if (foreground) {
            if ((state == PlaybackState.STATE_STOPPED || state == PlaybackState.STATE_ERROR) && !resumeOnNetworkRestore) {
                stopForeground(STOP_FOREGROUND_DETACH);
                foreground = false;
                lastNotifiedSignature = "";
                if (notifications != null) notifications.notify(NOTIFICATION, buildMediaNotification());
            } else {
                notifyIfChanged();
            }
        }
    }

    private void promote() {
        syncMediaSession();
        Notification notification = buildMediaNotification();
        if (!foreground) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION, notification);
            }
            foreground = true;
            lastNotifiedSignature = notificationSignature();
        } else {
            notifyIfChanged();
        }
    }

    private String notificationSignature() {
        boolean isPlaying = state == PlaybackState.STATE_PLAYING || (state == PlaybackState.STATE_BUFFERING && playWhenReady);
        String title = track == null ? "" : track.title();
        String artist = track == null ? "" : track.artist();
        String outName = output == null ? "" : output.name();
        int coverId = playerCover == null ? 0 : System.identityHashCode(playerCover);
        return title + "|" + artist + "|" + outName + "|" + isPlaying + "|" + coverId;
    }

    private void notifyIfChanged() {
        if (!foreground || notifications == null) return;
        String sig = notificationSignature();
        if (sig.equals(lastNotifiedSignature)) return;
        lastNotifiedSignature = sig;
        notifications.notify(NOTIFICATION, buildMediaNotification());
    }

    private Notification buildMediaNotification() {
        Intent launch = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent open = PendingIntent.getActivity(this, 0, launch,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        boolean isPlaying = state == PlaybackState.STATE_PLAYING || (state == PlaybackState.STATE_BUFFERING && playWhenReady);
        String title = track == null ? "声屿音乐" : track.title();
        String subtitle = track == null ? "准备播放"
                : (output != null ? "正在投放：" + output.name() + " · " + track.artist() : track.artist());
        Notification.Action prev = new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_media_prev), "上一首", serviceAction(ACTION_PREV, 1)).build();
        Notification.Action toggle = new Notification.Action.Builder(
                Icon.createWithResource(this, isPlaying ? R.drawable.ic_media_pause : R.drawable.ic_media_play),
                isPlaying ? "暂停" : "播放", serviceAction(ACTION_TOGGLE, 2)).build();
        Notification.Action next = new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_media_next), "下一首", serviceAction(ACTION_NEXT, 3)).build();
        Notification.MediaStyle style = new Notification.MediaStyle()
                .setMediaSession(mediaSession.getSessionToken())
                .setShowActionsInCompactView(0, 1, 2);
        Notification.Builder builder = new Notification.Builder(this, PLAYBACK_CHANNEL)
                .setSmallIcon(R.drawable.notification_icon)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setSubText(output != null ? output.name() : "声屿音乐")
                .setContentIntent(open)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setColorized(true)
                .setShowWhen(false)
                .setOngoing(isPlaying)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(prev)
                .addAction(toggle)
                .addAction(next)
                .setStyle(style);
        if (playerCover != null && !playerCover.isRecycled()) builder.setLargeIcon(playerCover);
        return builder.build();
    }

    private PendingIntent serviceAction(String action, int code) {
        Intent intent = new Intent(this, PlaybackService.class).setAction(action);
        return PendingIntent.getForegroundService(this, code, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void syncMediaSession() {
        if (mediaSession == null) return;
        if (!mediaSession.isActive()) mediaSession.setActive(true);
        if (track != null) {
            int coverId = playerCover == null ? 0 : System.identityHashCode(playerCover);
            String metaSig = track.audio() + "|" + track.title() + "|" + track.artist() + "|" + duration + "|" + coverId;
            if (!metaSig.equals(lastMetadataSignature)) {
                lastMetadataSignature = metaSig;
                String artist = track.artist().isEmpty() ? "未知艺人" : track.artist();
                String album = output != null ? output.name() : "声屿音乐";
                MediaMetadata.Builder meta = new MediaMetadata.Builder()
                        .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, track.audio())
                        .putString(MediaMetadata.METADATA_KEY_TITLE, track.title())
                        .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, track.title())
                        .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                        .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, artist)
                        .putString(MediaMetadata.METADATA_KEY_ALBUM, album)
                        .putLong(MediaMetadata.METADATA_KEY_DURATION, Math.max(0, duration));
                if (playerCover != null && !playerCover.isRecycled()) {
                    meta.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, playerCover);
                    meta.putBitmap(MediaMetadata.METADATA_KEY_ART, playerCover);
                }
                mediaSession.setMetadata(meta.build());
            }
        }
        syncPlaybackStateOnly();
    }

    private void syncPlaybackStateOnly() {
        if (mediaSession == null) return;
        float speed = state == PlaybackState.STATE_PLAYING ? 1.0f : 0f;
        PlaybackState playbackState = new PlaybackState.Builder()
                .setActions(MEDIA_ACTIONS)
                .setState(state, Math.max(0, position), speed, SystemClock.elapsedRealtime())
                .build();
        mediaSession.setPlaybackState(playbackState);
    }

    private Snapshot snapshot() {
        return new Snapshot(index >= 0 ? queue.get(index) : null, track, output, state,
                position, duration, index, volume, message, quality, order.mode(), adjacentPlayable(-1) >= 0,
                adjacentPlayable(1) >= 0, playerCover);
    }

    private void publishProgressOnly() {
        if (listener != null) listener.accept(snapshot());
    }

    private void publish() {
        CoverRequest request = track == null ? null : new CoverRequest(track, index >= 0 ? queue.get(index).first() : track);
        if (!java.util.Objects.equals(coverRequest, request)) loadMediaCover(request);
        syncMediaSession();
        notifyIfChanged();
        if (listener != null) listener.accept(snapshot());
    }
    private void loadMediaCover(CoverRequest request) {
        boolean sameRecording = request != null && coverRequest != null
                && request.recording().audio().equals(coverRequest.recording().audio());
        coverRequest = request;
        if (sameRecording && playerCover != null) return;
        playerCover = null;
        if (coverTask != null) coverTask.cancel(true);
        if (request == null) return;
        playerCover = CoverArt.cachedThumbnail(CoverArt.Thumbnail.forSong(request.track()));
        if (playerCover == null) {
            playerCover = CoverArt.cachedThumbnail(CoverArt.Thumbnail.forSong(request.recording()));
        }
        coverTask = coverLoader.submit(() -> {
            Bitmap image = CoverArt.forSong(request.track(), request.recording());
            if (image == null) return;
            main.post(() -> {
                if (!request.equals(coverRequest)) return;
                playerCover = image;
                publish();
            });
        });
    }

    private void saveSession(boolean force) {
        if (statePrefs == null || queue.isEmpty() || index < 0 || index >= queue.size()) return;
        long nowMs = SystemClock.elapsedRealtime();
        if (!force && nowMs - lastSavedAt < 4_000L) return;
        lastSavedAt = nowMs;
        try {
            int limit = Math.min(queue.size(), 50);
            int start = index >= limit ? index - limit + 1 : 0;
            int savedIndex = index - start;
            org.json.JSONArray arr = new org.json.JSONArray();
            for (int i = start; i < start + limit && i < queue.size(); i++) {
                arr.put(queue.get(i).json());
            }
            boolean active = playWhenReady && (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING);
            statePrefs.edit()
                    .putString("queue", arr.toString())
                    .putInt("index", savedIndex)
                    .putLong("position", Math.max(0, position))
                    .putLong("duration", Math.max(0, duration))
                    .putString("mode", order.mode().name())
                    .putBoolean("wasPlaying", active)
                    .apply();
        } catch (Exception ignored) {
        }
    }

    private void restoreLastSession() {
        if (statePrefs == null) return;
        String raw = statePrefs.getString("queue", "");
        if (raw.isEmpty()) return;
        try {
            org.json.JSONArray arr = new org.json.JSONArray(raw);
            List<Catalog.Song> restored = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONArray songArr = arr.optJSONArray(i);
                if (songArr == null) continue;
                Catalog.Song song = Catalog.Song.from(songArr);
                if (song != null && !song.tracks().isEmpty()) restored.add(song);
            }
            int savedIndex = statePrefs.getInt("index", -1);
            if (restored.isEmpty() || savedIndex < 0 || savedIndex >= restored.size()) return;
            PlaybackOrder.Mode mode = PlaybackOrder.Mode.SEQUENTIAL;
            try { mode = PlaybackOrder.Mode.valueOf(statePrefs.getString("mode", mode.name())); }
            catch (IllegalArgumentException ignored) {}
            queue = restored;
            index = savedIndex;
            order.reset(queue.size(), index, mode);
            track = queue.get(index).first();
            long savedDuration = statePrefs.getLong("duration", track.duration());
            duration = savedDuration > 0 ? savedDuration : track.duration();
            long savedPos = Math.max(0, statePrefs.getLong("position", 0));
            position = duration > 0 ? Math.min(savedPos, duration) : savedPos;
            pendingSeek = position;
            state = PlaybackState.STATE_PAUSED;
            playWhenReady = false;
            if (statePrefs.getBoolean("wasPlaying", false)) {
                message = "后台曾被系统回收，点播放从上次位置继续";
                statePrefs.edit().putBoolean("wasPlaying", false).apply();
            }
            publish();
        } catch (Exception ignored) {
        }
    }

    @Override public void onDestroy() {
        saveSession(true);
        revision++;
        listener = null;
        main.removeCallbacksAndMessages(null);
        if (selectionTask != null) selectionTask.cancel(true);
        coverRequest = null;
        if (coverTask != null) coverTask.cancel(true);
        coverLoader.shutdownNow();
        prewarmer.shutdownNow();
        selection.shutdownNow();
        sources.shutdownNow();
        releasePlayer();
        stopCastKeepalive();
        if (castWake.isHeld()) castWake.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        if (noisyRegistered) {
            unregisterReceiver(noisyReceiver);
            noisyRegistered = false;
        }
        if (connectivity != null && networkCallback != null) {
            try { connectivity.unregisterNetworkCallback(networkCallback); } catch (Exception ignored) {}
            networkCallback = null;
        }
        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
            mediaSession = null;
        }
        if (foreground) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            foreground = false;
        }
        if (notifications != null) {
            notifications.cancel(NOTIFICATION);
        }
        network.execute(() -> closeRemote(false));
        network.shutdown();
        super.onDestroy();
    }
}
