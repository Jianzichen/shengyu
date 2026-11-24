package com.tinghe.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.session.PlaybackState;
import android.os.Binder;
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
    private static final String PLAYBACK_CHANNEL = "playback_service";
    private static final int NOTIFICATION = 42;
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
    private final PlaybackOrder order = new PlaybackOrder();
    private final Link binder = new Link();
    private final Runnable tick = this::tick;
    private List<Catalog.Song> queue = Collections.emptyList();
    private Catalog.Track firstChoice;
    private Future<?> selectionTask;
    private PlaybackFallback fallback;
    private PlaybackFallback.Session resolution;
    private PlaybackFallback.Hit activeHit;
    private PlaybackFallback.Route notifiedSwitch;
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
    private boolean advancingQueue;
    private boolean foreground;
    private boolean prepared;
    private boolean playWhenReady;
    private boolean focused;
    private boolean resumeOnFocusGain;
    private String message = "";
    private String quality = "";
    private String playingSource = "";
    private Catalog.Track track;
    private Renderer.Device output;
    private Renderer.Device activeDevice;
    private String activeUri;
    private volatile int revision;
    private MediaPlayer player;
    private CoverRequest coverRequest;
    private Bitmap playerCover;
    private Future<?> coverTask;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private PowerManager.WakeLock castWake;
    private Consumer<Snapshot> listener;
    private AudioRelay relay;
    private Renderer.Device workerDevice;
    private String workerUri;

    private record CoverRequest(Catalog.Track track, Catalog.Track recording) {}

    @Override public void onCreate() {
        super.onCreate();
        fallback = new PlaybackFallback(this, new LxSources(this), sources);
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.cancel(43);
        notifications.deleteNotificationChannel("media_playback_compat");
        notifications.deleteNotificationChannel("media_playback");
        notifications.deleteNotificationChannel("music");
        NotificationChannel channel = new NotificationChannel(PLAYBACK_CHANNEL, "后台播放", NotificationManager.IMPORTANCE_LOW);
        channel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.setShowBadge(false);
        notifications.createNotificationChannel(channel);
        audio = getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(AUDIO)
                .setWillPauseWhenDucked(false).setOnAudioFocusChangeListener(this::onAudioFocusChange, main).build();
        castWake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Tinghe:Cast");
        castWake.setReferenceCounted(false);
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    void observe(Consumer<Snapshot> callback) {
        listener = callback;
        if (listener != null) listener.accept(snapshot());
    }

    List<Catalog.Song> queue() { return queue; }
    List<Integer> queueOrder() { return order.indices(); }
    PlaybackFallback.Health sourceHealth(LxSources.Source source) { return fallback.health(source); }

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
        queue = new ArrayList<>(songs);
        index = selected;
        order.reset(queue.size(), index, mode);
        fallback.retryUnavailable(queue.get(index).first());
        startCurrent(null, 0, true);
    }

    void chooseSource(Catalog.Track preferred) {
        if (index >= 0 && queue.get(index).tracks().contains(preferred) && preferred.hasPlaybackReference()) {
            fallback.retryUnavailable(preferred);
            startCurrent(preferred, 0, true);
        }
    }

    void changeMode(PlaybackOrder.Mode mode) {
        if (mode != order.mode()) order.reset(queue.size(), index, mode);
        publish();
    }

    void jumpTo(int selected) {
        if (selectableAt(selected)) {
            index = selected;
            fallback.retryUnavailable(queue.get(index).first());
            startCurrent(null, 0, true);
        }
    }

    void chooseOutput(Renderer.Device device) {
        if (output == null ? device == null : output.equals(device)) return;
        output = device;
        volume = -1;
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
        if (resumeOnFocusGain) return;
        if (state == PlaybackState.STATE_ERROR || state == PlaybackState.STATE_STOPPED) {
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
        }
    }

    private void pause() {
        resumeOnFocusGain = false;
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
        setState(PlaybackState.STATE_PAUSED, "");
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
                    setState(PlaybackState.STATE_PAUSED, "");
                }
                break;
            case AudioManager.AUDIOFOCUS_LOSS:
                pause();
                break;
            default:
                // Short notifications can lower volume through Android's automatic ducking.
                break;
        }
    }

    void seek(long target) {
        if (track == null) return;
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
        publish();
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
        advancingQueue = advancing;
        Catalog.Song song = queue.get(index);
        Catalog.Track original = preferred == null ? song.first() : preferred;
        notifiedSwitch = null;
        firstChoice = preferred;
        track = original;
        playWhenReady = play;
        pendingSeek = from;
        resolution = fallback.session(original, output != null && output.sonos()
                ? Catalog.Quality.SONOS : Catalog.Quality.BEST);
        select();
    }

    private void select() {
        int currentRevision = ++revision;
        if (selectionTask != null) selectionTask.cancel(true);
        main.removeCallbacks(tick);
        releasePlayer();
        activeDevice = null;
        activeUri = null;
        activeHit = null;
        playingSource = "";
        position = pendingSeek;
        duration = track.duration();
        quality = "";
        setState(PlaybackState.STATE_BUFFERING, "");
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
        Catalog.Media media = hit.media();
        Catalog.Track original = resolution.original;
        Catalog.Track target = media.track();
        track = new Catalog.Track(original.title(), original.artist(), original.source(), original.audio(),
                original.type(), original.artwork().isEmpty() ? target.artwork() : original.artwork(),
                original.duration(), original.sourceDetails());
        quality = media.label();
        position = pendingSeek;
        duration = track.duration();
        setState(PlaybackState.STATE_BUFFERING, "");
        main.postDelayed(() -> {
            if (currentRevision == revision && output == null && !prepared) fallback();
        }, PlaybackFallback.STEP_MS);
        if (output == null) local(currentRevision, media);
        else cast(currentRevision, output, new Catalog.Media(track, media.address(), media.type(), media.rate(), media.flac()));
    }

    private void confirmSource(boolean playing) {
        fallback.succeeded(resolution, activeHit);
        playingSource = fallback.sourceName(resolution, activeHit);
        String platform = fallback.switchedPlatform(activeHit);
        if (playing && !platform.isEmpty() && !activeHit.route().equals(notifiedSwitch)) {
            notifiedSwitch = activeHit.route();
            Toast.makeText(this, getString(R.string.cross_platform_switched, platform), Toast.LENGTH_SHORT).show();
        }
    }

    private void local(int currentRevision, Catalog.Media media) {
        MediaPlayer next = new MediaPlayer();
        player = next;
        try {
            next.setAudioAttributes(AUDIO);
            next.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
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
                if (currentRevision == revision && player == failed) fallback();
                return true;
            });
            next.setOnCompletionListener(finished -> {
                if (currentRevision == revision && player == finished && playWhenReady) completed();
            });
            next.setDataSource(this, android.net.Uri.parse(media.address()),
                    Collections.singletonMap("User-Agent", Catalog.AUDIO_USER_AGENT));
            next.prepareAsync();
        } catch (Exception unavailable) {
            fallback();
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
        confirmSource(true);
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
        if (activeDevice != null) {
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
                        if (SystemClock.elapsedRealtime() > remoteDeadline) fallback();
                        else schedule(1_300);
                    });
                }
            });
        } else if (player != null && prepared && player.isPlaying()) {
            position = player.getCurrentPosition();
            publish();
            schedule(500);
        }
    }

    private void reportRemote(int currentRevision, Renderer.State remote, String relayError) {
        if (currentRevision != revision) return;
        long time = SystemClock.elapsedRealtime();
        boolean ours = activeUri.equals(remote.uri());
        boolean playing = remote.transport().equals("PLAYING");
        boolean paused = remote.transport().equals("PAUSED_PLAYBACK");
        boolean stopped = remote.transport().equals("STOPPED") || remote.transport().equals("NO_MEDIA_PRESENT");
        if (relayError != null && (!remoteStarted || stopped)) {
            fallback();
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
            remoteDeadline = time + 12_000;
            position = remote.position();
            // The two UPnP replies can straddle the end of the track.
            if (playing && (position > 0 || lastRemotePlayingReport == 0)) {
                lastRemotePlayingPosition = position;
                lastRemotePlayingReport = time;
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
            playWhenReady = false;
            setState(PlaybackState.STATE_STOPPED, "");
            return;
        } else if (remoteStarted && !ours && !remote.uri().isEmpty()) {
            setState(PlaybackState.STATE_STOPPED, "音响已切换到其他内容");
            return;
        } else if (!remoteStarted && time > remoteDeadline) {
            fallback();
            return;
        } else if (remoteStarted && time > remoteDeadline) {
            fallback();
            return;
        }
        schedule(state == PlaybackState.STATE_PAUSED ? 2_200 : 900);
    }

    private void completed() {
        int next = order.afterCompletion(index, this::playableAt);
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
        select();
    }

    private void failPlayback(String detail) {
        revision++;
        main.removeCallbacks(tick);
        releasePlayer();
        playWhenReady = false;
        activeDevice = null;
        activeUri = null;
        quality = "";
        network.execute(() -> closeRemote(true));
        setState(PlaybackState.STATE_ERROR, detail);
    }

    private void schedule(long delay) {
        main.removeCallbacks(tick);
        main.postDelayed(tick, delay);
    }

    private void releasePlayer() {
        prepared = false;
        if (player != null) {
            player.release();
            player = null;
        }
        releaseFocus();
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

    private void setState(int next, String detail) {
        state = next;
        message = detail;
        boolean needsWake = output != null && (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING);
        long time = SystemClock.elapsedRealtime();
        if (needsWake && (!castWake.isHeld() || time > wakeUntil - 5_000)) {
            castWake.acquire(25_000);
            wakeUntil = time + 25_000;
        }
        if (!needsWake && castWake.isHeld()) {
            castWake.release();
            wakeUntil = 0;
        }
        publish();
        if (foreground && (state == PlaybackState.STATE_STOPPED || state == PlaybackState.STATE_ERROR)) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            foreground = false;
        }
    }

    private void promote() {
        if (foreground) return;
        Intent launch = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, PLAYBACK_CHANNEL)
                .setSmallIcon(R.drawable.notification_icon).setContentTitle("听合")
                .setContentText("后台播放").setContentIntent(open).setShowWhen(false)
                .setOngoing(true).setVisibility(Notification.VISIBILITY_SECRET).build();
        startForeground(NOTIFICATION, notification);
        foreground = true;
    }
    private Snapshot snapshot() {
        return new Snapshot(index >= 0 ? queue.get(index) : null, track, output, state,
                position, duration, index, volume, message, quality, order.mode(), adjacentPlayable(-1) >= 0,
                adjacentPlayable(1) >= 0, playerCover);
    }

    private void publish() {
        CoverRequest request = track == null ? null : new CoverRequest(track, index >= 0 ? queue.get(index).first() : track);
        if (!java.util.Objects.equals(coverRequest, request)) loadMediaCover(request);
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

    @Override public void onDestroy() {
        revision++;
        listener = null;
        main.removeCallbacksAndMessages(null);
        if (selectionTask != null) selectionTask.cancel(true);
        coverRequest = null;
        if (coverTask != null) coverTask.cancel(true);
        coverLoader.shutdownNow();
        selection.shutdownNow();
        sources.shutdownNow();
        releasePlayer();
        if (castWake.isHeld()) castWake.release();
        network.execute(() -> closeRemote(false));
        network.shutdown();
        super.onDestroy();
    }
}
