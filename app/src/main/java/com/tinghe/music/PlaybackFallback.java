package com.tinghe.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.LruCache;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

final class PlaybackFallback {
    static final int STEP_MS = 3_000;
    private static final int OTHER_DIRECT_STEP_MS = 6_000;
    private static final int LX_STEP_MS = 6_000;
    private static final int NETWORK_BUDGET_MS = 14_000;
    private static final int LX_STARTUP_BUDGET_MS = 2_200;
    private static final String NEGATIVE_CACHE_REVISION = "6:";
    private static final long DAY_MS = TimeUnit.HOURS.toMillis(24);
    private static final long LINK_MS = TimeUnit.SECONDS.toMillis(90);
    private static final ThreadLocal<Long> DEADLINE = new ThreadLocal<>();
    private static final Object STORE_LOCK = new Object();
    private static final Pattern VERSION = Pattern.compile(
            "\\s*(?:[\\[(]\\s*(?:live\\b|现场(?:版)?|演唱会(?:版)?|伴奏(?:版)?|instrumental\\b|feat\\b|ft\\b)[^\\])]*[\\])]"
            + "|[-–—]\\s*(?:live\\b|现场(?:版)?|演唱会(?:版)?|伴奏(?:版)?|instrumental\\b).*"
            + "|(?:[\\s-]+)(?:feat|ft)(?:\\.\\s*|\\s+).*)\\s*$");
    private static final Pattern TRAILING_PARENS = Pattern.compile("\\s*[\\[(]([^\\])]+)[\\])]\\s*$");
    private static final Pattern EDITION_TAG = Pattern.compile(
            "(?:remix|dj|cover|inst|instrumental|karaoke|acoustic|piano|guitar|demo|sped\\s*up|slowed|nightcore|ver\\b|version|mix\\b|翻唱|伴奏|纯音乐|慢摇|变速|加速|降调|动感|旋律|钢琴|吉他|吉他版|现场|版)",
            Pattern.CASE_INSENSITIVE);

    interface Access {
        Catalog.Media direct(Catalog.Track track, Catalog.Quality quality) throws Exception;
        Catalog.Media lx(LxSources.Source source, Catalog.Track track, Catalog.Quality quality, String rejected)
                throws Exception;
        Catalog.Page<Catalog.Track> search(String platform, String query) throws Exception;
    }

    enum Tier { DIRECT, OTHER_DIRECT, SAME_PLATFORM, OTHER_PLATFORM }

    record Route(Tier tier, Catalog.Track target, String source) {}
    record Hit(Route route, Catalog.Media media) {}
    record Health(int successes, int failures, boolean abnormal) {}
    private record CachedLink(Hit hit, long expires) {}

    static final class Session {
        final Catalog.Track original;
        final Catalog.Quality quality;
        final List<LxSources.Source> installed;
        final String configuration;
        final boolean allowCrossPlatform;
        final List<Catalog.Track> knownAlternatives;
        final Map<Route, String> rejected = new HashMap<>();
        final Set<Route> refreshed = new HashSet<>();
        final Set<Route> crossAttempts = ConcurrentHashMap.newKeySet();
        final long[] remaining = new long[Tier.values().length];
        long networkBudget = NETWORK_BUDGET_MS;
        volatile List<Catalog.Track> crossMatches;
        boolean incomplete;
        boolean useCache = true;
        Route remembered;
        Hit confirmed;
        int sonosCompatibilityStep;

        Session(Catalog.Track original, Catalog.Quality quality, List<LxSources.Source> installed,
                String configuration) {
            this(original, quality, installed, configuration, true);
        }

        Session(Catalog.Track original, Catalog.Quality quality, List<LxSources.Source> installed,
                String configuration, boolean allowCrossPlatform) {
            this(original, quality, installed, configuration, allowCrossPlatform, java.util.Collections.emptyList());
        }

        Session(Catalog.Track original, Catalog.Quality quality, List<LxSources.Source> installed,
                String configuration, boolean allowCrossPlatform, List<Catalog.Track> knownAlternatives) {
            this.original = original;
            this.quality = quality;
            this.installed = installed;
            this.configuration = configuration;
            this.allowCrossPlatform = allowCrossPlatform;
            this.knownAlternatives = knownAlternatives == null
                    ? java.util.Collections.emptyList()
                    : new ArrayList<>(knownAlternatives);
            for (Tier tier : Tier.values()) remaining[tier.ordinal()] = tierLimit(tier);
        }
    }

    private final SharedPreferences store;
    private final LruCache<String, CachedLink> links = new LruCache<>(96);
    private final LxSources lx;
    private final ExecutorService workers;
    private final Access access;

    PlaybackFallback(Context context, LxSources lx, ExecutorService workers) {
        this(context, lx, workers, new Access() {
            @Override public Catalog.Media direct(Catalog.Track track, Catalog.Quality quality) throws Exception {
                Catalog.Media media = Catalog.resolve(track, quality);
                if (media == null) throw new Catalog.Restricted();
                MediaProbe.verify(media, track.duration());
                return media;
            }

            @Override public Catalog.Media lx(LxSources.Source source, Catalog.Track track,
                                              Catalog.Quality quality, String rejected) throws Exception {
                return lx.resolve(source, track, quality, rejected);
            }

            @Override public Catalog.Page<Catalog.Track> search(String platform, String query) throws Exception {
                return ChineseSources.search(platform, query, 1);
            }
        });
    }

    PlaybackFallback(Context context, LxSources lx, ExecutorService workers, Access access) {
        store = context.getSharedPreferences("playback_fallback", Context.MODE_PRIVATE);
        this.lx = lx;
        this.workers = workers;
        this.access = access;
    }

    static int remainingNetworkTime() throws SocketTimeoutException {
        Long deadline = DEADLINE.get();
        if (Thread.currentThread().isInterrupted()) throw new SocketTimeoutException("已取消取流");
        if (deadline == null) return Integer.MAX_VALUE;
        long millis = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        if (millis <= 0) throw new SocketTimeoutException("取流超时");
        return (int) millis;
    }

    Session session(Catalog.Track track, Catalog.Quality quality) {
        return session(track, quality, true);
    }

    Session session(Catalog.Track track, Catalog.Quality quality, boolean allowCrossPlatform) {
        return session(track, quality, allowCrossPlatform, java.util.Collections.emptyList());
    }

    Session session(Catalog.Track track, Catalog.Quality quality, boolean allowCrossPlatform,
                    List<Catalog.Track> knownAlternatives) {
        List<LxSources.Source> installed = new ArrayList<>(lx.all());
        installed.sort(Comparator.comparing(source -> health(source).abnormal()));
        return new Session(track, quality, installed, lx.configuration(), allowCrossPlatform, knownAlternatives);
    }

    boolean canRecover(Catalog.Track track) {
        String key = LxSources.platform(LxSources.upstream(track));
        if (key.isEmpty()) return false;
        return canMatch(track) || lx.all().stream().anyMatch(source -> LxSources.supports(source, track, Catalog.Quality.BEST));
    }

    boolean unavailable(Catalog.Track track) { return negative(track, lx.configuration()); }

    void retryUnavailable(Catalog.Track track) {
        if (unavailable(track)) store.edit().remove(negativeKey(track)).apply();
    }

    void prewarm(Catalog.Track track, Catalog.Quality quality) {
        if (track == null || !track.hasPlaybackReference() || unavailable(track)) return;
        Session session = session(track, quality, true);
        try {
            Hit hit = select(session);
            if (hit != null && hit.route().tier() != Tier.DIRECT) {
                succeeded(session, hit);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {}
    }

    Hit select(Session session) throws InterruptedException {
        if (negative(session.original, session.configuration)) return null;
        Route remembered = session.useCache ? readRoute(store.getString(positiveKey(session), "")) : null;
        session.useCache = false;
        for (Tier tier : Tier.values()) {
            if (!session.allowCrossPlatform && (tier == Tier.OTHER_DIRECT || tier == Tier.OTHER_PLATFORM)) {
                session.remaining[tier.ordinal()] = 0;
                continue;
            }
            if (remembered != null && remembered.tier() == tier) {
                Hit cached = cached(session, remembered);
                if (cached != null) return cached;
            }
            Hit hit = bounded(session, tier, progress -> switch (tier) {
                case DIRECT -> direct(session, progress);
                case OTHER_DIRECT -> crossDirect(session, progress);
                case SAME_PLATFORM -> scripts(session, tier, java.util.Collections.singletonList(session.original), progress);
                case OTHER_PLATFORM -> crossPlatform(session, progress);
            });
            if (hit != null) return hit;
            session.remaining[tier.ordinal()] = 0;
        }
        return null;
    }

    private Hit cached(Session session, Route remembered) throws InterruptedException {
        if (remembered.tier() == Tier.OTHER_DIRECT) {
            if (remembered.target().blocksDirectPlayback() || session.rejected.containsKey(remembered)) return null;
            Hit hit = bounded(session, Tier.OTHER_DIRECT, STEP_MS, progress -> resolve(session, remembered, null, progress));
            session.crossAttempts.add(remembered);
            session.remembered = remembered;
            return hit;
        }
        String key = positiveKey(session);
        LxSources.Source source = find(session, remembered.source());
        if (source == null || !LxSources.supports(source, remembered.target(), session.quality)) return null;
        CachedLink cached = links.get(key);
        if (cached != null && cached.expires() > System.currentTimeMillis()
                && remembered.equals(cached.hit().route())) return cached.hit();
        int limit = session.installed.size() > 1 ? LX_STEP_MS / 2 : LX_STEP_MS;
        Hit hit = bounded(session, remembered.tier(), limit, progress -> resolve(session, remembered, source, progress));
        session.remembered = remembered;
        return hit;
    }

    private Hit direct(Session session, Progress progress) throws Exception {
        Catalog.Track target = session.original;
        if (target.blocksDirectPlayback()) return null;
        if (LxSources.provided(target)) {
            String audio = LxSources.upstream(target);
            String name = target.source();
            for (String platform : ChineseSources.PLATFORMS) {
                if (LxSources.platformKey(platform).equals(LxSources.platform(audio))) name = platform;
            }
            target = new Catalog.Track(target.title(), target.artist(), name, audio, target.type(),
                    target.artwork(), target.duration(), target.sourceDetails());
        }
        Route route = new Route(Tier.DIRECT, target, "");
        if (!session.rejected.containsKey(route)) return resolve(session, route, null, progress);
        if (session.sonosCompatibilityStep > 0) {
            String rejected = session.rejected.get(route);
            Catalog.Quality[] policies = {Catalog.Quality.SONOS_STANDARD, Catalog.Quality.COMPATIBLE};
            int start = session.sonosCompatibilityStep - 1;
            for (int i = start; i < policies.length; i++) {
                session.sonosCompatibilityStep = i + 2;
                try {
                    Catalog.Media candidate = access.direct(target, policies[i]);
                    if (candidate != null && !candidate.address().equals(rejected)) return new Hit(route, candidate);
                } catch (Catalog.Restricted noStream) {
                    // Try the next device-compatible format.
                } catch (InterruptedException cancelled) {
                    throw cancelled;
                } catch (Exception unavailable) {
                    progress.incomplete = true;
                }
            }
            session.sonosCompatibilityStep = 0;
        }
        return null;
    }

    private Hit crossDirect(Session session, Progress progress) throws Exception {
        List<Catalog.Track> matches = crossMatches(session, progress);
        Map<String, List<Route>> alternatives = new LinkedHashMap<>();
        for (String platform : ChineseSources.PLATFORMS) {
            String key = LxSources.platformKey(platform);
            for (Catalog.Track match : matches) {
                if (match.blocksDirectPlayback() || !key.equals(LxSources.platform(LxSources.upstream(match)))) continue;
                Route route = new Route(Tier.OTHER_DIRECT, match, "");
                if (!session.crossAttempts.contains(route)) {
                    alternatives.computeIfAbsent(key, ignored -> new ArrayList<>()).add(route);
                }
            }
        }
        int remainingPlatforms = alternatives.size();
        for (List<Route> routes : alternatives.values()) {
            int budget = Math.max(1, remainingNetworkTime() / remainingPlatforms);
            remainingPlatforms--;
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(budget);
            Future<Hit> attempt = workers.submit(() -> within(deadline, () -> {
                for (Route route : routes) {
                    remainingNetworkTime();
                    session.crossAttempts.add(route);
                    Hit hit = resolve(session, route, null, progress);
                    if (hit != null) return hit;
                }
                return null;
            }));
            try {
                Hit hit = attempt.get(budget, TimeUnit.MILLISECONDS);
                if (hit != null) return hit;
            } catch (ExecutionException | TimeoutException unavailable) {
                progress.incomplete = true;
            } finally {
                attempt.cancel(true);
            }
        }
        return null;
    }

    private Hit crossPlatform(Session session, Progress progress) throws Exception {
        if (session.installed.isEmpty()) return null;
        return scripts(session, Tier.OTHER_PLATFORM, crossMatches(session, progress), progress);
    }

    private List<Catalog.Track> crossMatches(Session session, Progress progress) throws InterruptedException, SocketTimeoutException {
        if (session.crossMatches != null) return session.crossMatches;
        Catalog.Track track = session.original;
        if (!canMatch(track)) return java.util.Collections.emptyList();
        Map<String, Catalog.Track> matches = new LinkedHashMap<>();
        String originalPlatform = LxSources.platform(LxSources.upstream(track));
        String originalUpstream = LxSources.upstream(track);
        Set<String> coveredPlayablePlatforms = new HashSet<>();
        for (Catalog.Track known : session.knownAlternatives) {
            if (known == null || !known.hasPlaybackReference()) continue;
            String up = LxSources.upstream(known);
            if (up.equals(originalUpstream)) continue;
            if (matches(track, known)) {
                matches.putIfAbsent(up, known);
                if (!known.blocksDirectPlayback()) {
                    coveredPlayablePlatforms.add(LxSources.platform(up));
                }
            }
        }
        List<Callable<Catalog.Page<Catalog.Track>>> jobs = new ArrayList<>();
        String query = searchTitle(track.title()) + " " + track.artist();
        int searchTime = Math.min(2_600, Math.max(1_000, remainingNetworkTime() * 2 / 3));
        if (searchTime <= 0) throw new SocketTimeoutException();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(searchTime);
        for (String platform : ChineseSources.PLATFORMS) {
            String key = LxSources.platformKey(platform);
            if (key.equals(originalPlatform) || coveredPlayablePlatforms.contains(key)) continue;
            jobs.add(() -> within(deadline, () -> access.search(platform, query)));
        }
        if (!jobs.isEmpty()) {
            for (Future<Catalog.Page<Catalog.Track>> result : workers.invokeAll(jobs, searchTime, TimeUnit.MILLISECONDS)) {
                try {
                    Catalog.Page<Catalog.Track> page = result.get();
                    for (Catalog.Track candidate : page.items()) {
                        if (matches(track, candidate)) {
                            matches.putIfAbsent(LxSources.upstream(candidate), candidate);
                        }
                    }
                    if (page.more()) progress.incomplete = true;
                } catch (java.util.concurrent.CancellationException | ExecutionException unavailable) {
                    progress.incomplete = true;
                }
            }
        }
        List<Catalog.Track> ordered = new ArrayList<>(matches.values());
        ordered.sort(Comparator.comparingLong(candidate -> Math.abs(track.duration() - candidate.duration())));
        remainingNetworkTime();
        if (!ordered.isEmpty() || !progress.incomplete) session.crossMatches = ordered;
        return ordered;
    }

    private Hit scripts(Session session, Tier tier, List<Catalog.Track> targets, Progress progress) throws Exception {
        List<Route> routes = new ArrayList<>();
        for (Catalog.Track target : targets) {
            for (LxSources.Source source : session.installed) {
                Route route = new Route(tier, target, source.id());
                if (LxSources.supports(source, target, session.quality) && !session.rejected.containsKey(route)
                        && !route.equals(progress.remembered)) routes.add(route);
            }
        }
        for (int i = 0; i < routes.size(); i++) {
            Route route = routes.get(i);
            LxSources.Source source = find(session, route.source());
            int remaining = remainingNetworkTime();
            // Script setup and the media probe share this budget. Additional matches must not
            // reduce the first attempt to a slice shorter than either operation.
            int share = Math.min(remaining, Math.max(LX_STARTUP_BUDGET_MS, remaining / (routes.size() - i)));
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(share);
            Hit hit = within(deadline, () -> resolve(session, route, source, progress));
            if (hit != null) return hit;
        }
        return null;
    }

    private Hit resolve(Session session, Route route, LxSources.Source source, Progress progress) throws Exception {
        remainingNetworkTime();
        if (source != null) progress.running.set(source);
        boolean usable = false;
        try {
            Catalog.Media media = source == null ? access.direct(route.target(), session.quality)
                    : access.lx(source, route.target(), session.quality, session.rejected.get(route));
            usable = media != null && !media.address().isEmpty();
            if (usable) return new Hit(route, media);
        } catch (Catalog.Restricted unavailable) {
            // This route explicitly returned no usable audio.
        } catch (InterruptedException cancelled) {
            throw cancelled;
        } catch (Exception unavailable) {
            progress.incomplete = true;
        } finally {
            if (source != null && progress.running.compareAndSet(source, null)
                    && !usable && !Thread.currentThread().isInterrupted()) {
                record(source, false);
            }
        }
        return null;
    }

    private interface Step { Hit run(Progress progress) throws Exception; }

    private static final class Progress {
        final AtomicReference<LxSources.Source> running = new AtomicReference<>();
        Route remembered;
        volatile boolean incomplete;
    }

    private static int tierLimit(Tier tier) {
        return switch (tier) {
            case DIRECT -> STEP_MS;
            case OTHER_DIRECT -> OTHER_DIRECT_STEP_MS;
            case SAME_PLATFORM, OTHER_PLATFORM -> LX_STEP_MS;
        };
    }

    private Hit bounded(Session session, Tier tier, Step step) throws InterruptedException {
        return bounded(session, tier, tierLimit(tier), step);
    }

    private Hit bounded(Session session, Tier tier, int limit, Step step) throws InterruptedException {
        int level = tier.ordinal();
        long remaining = Math.min(limit, Math.min(session.remaining[level], session.networkBudget));
        if (session.networkBudget <= 0) session.incomplete = true;
        if (remaining <= 0) return null;
        Progress progress = new Progress();
        progress.remembered = session.remembered;
        long started = System.nanoTime();
        long deadline = started + TimeUnit.MILLISECONDS.toNanos(remaining);
        Future<Hit> future = workers.submit(() -> within(deadline, () -> step.run(progress)));
        try {
            return future.get(remaining, TimeUnit.MILLISECONDS);
        } catch (TimeoutException expired) {
            progress.incomplete = true;
            LxSources.Source source = progress.running.getAndSet(null);
            if (source != null) record(source, false);
            return null;
        } catch (ExecutionException unavailable) {
            progress.incomplete = true;
            return null;
        } finally {
            future.cancel(true);
            long elapsed = Math.max(1, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            session.remaining[level] = Math.max(0, session.remaining[level] - elapsed);
            session.networkBudget = Math.max(0, session.networkBudget - elapsed);
            session.incomplete |= progress.incomplete;
        }
    }

    private static <T> T within(long deadline, Callable<T> work) throws Exception {
        Long previous = DEADLINE.get();
        DEADLINE.set(previous == null ? deadline : Math.min(deadline, previous));
        try { return work.call(); }
        finally {
            if (previous == null) DEADLINE.remove(); else DEADLINE.set(previous);
        }
    }

    void failed(Session session, Hit hit) {
        session.incomplete = true;
        Route route = hit.route();
        if (session.quality == Catalog.Quality.SONOS && route.tier() == Tier.DIRECT) {
            if (!session.rejected.containsKey(route) && hit.media().lossless()) {
                session.sonosCompatibilityStep = 1;
            } else if (session.sonosCompatibilityStep > 2) {
                session.sonosCompatibilityStep = 0;
            }
        } else {
            session.sonosCompatibilityStep = 0;
        }
        session.rejected.put(route, hit.media().address());
        if (route.source().isEmpty()) return;
        String key = positiveKey(session);
        CachedLink link = links.get(key);
        boolean cached = link != null && link.hit() == hit;
        links.remove(key);
        LxSources.Source source = find(session, route.source());
        if (source != null) record(source, false);
        if (cached && session.refreshed.add(route)) session.useCache = true;
        if (!session.useCache) session.remembered = route;
    }

    void succeeded(Session session, Hit hit) {
        if (hit.route().tier() == Tier.DIRECT) return;
        if (hit == session.confirmed) return;
        String key = positiveKey(session);
        if (hit.route().tier() == Tier.OTHER_DIRECT) {
            session.confirmed = hit;
            try {
                Route route = hit.route();
                store.edit().putString(key, new JSONObject().put("source", "")
                        .put("tier", route.tier().name()).put("track", route.target().json()).toString()).apply();
            } catch (JSONException impossible) {
                throw new IllegalStateException(impossible);
            }
            return;
        }
        LxSources.Source source = find(session, hit.route().source());
        if (source == null) return;
        CachedLink cached = links.get(key);
        session.confirmed = hit;
        record(source, true);
        if (cached != null && cached.hit() == hit) return;
        links.put(key, new CachedLink(hit, System.currentTimeMillis() + LINK_MS));
        try {
            Route route = hit.route();
            store.edit().putString(key, new JSONObject().put("source", route.source())
                    .put("tier", route.tier().name()).put("track", route.target().json()).toString()).apply();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    String sourceName(Session session, Hit hit) {
        LxSources.Source source = find(session, hit.route().source());
        return source == null ? switchedPlatform(hit) : source.name();
    }

    String switchedPlatform(Hit hit) {
        Tier tier = hit.route().tier();
        return tier == Tier.OTHER_DIRECT || tier == Tier.OTHER_PLATFORM ? hit.route().target().source() : "";
    }

    boolean rememberUnavailable(Session session) {
        if (session.quality != Catalog.Quality.BEST || session.incomplete || !session.configuration.equals(lx.configuration())
                || negative(session.original, session.configuration)) return false;
        store.edit().putString(negativeKey(session.original), (System.currentTimeMillis() + DAY_MS) + ":"
                + NEGATIVE_CACHE_REVISION + session.configuration.hashCode()).apply();
        return true;
    }

    Health health(LxSources.Source source) {
        String history = store.getString("health:" + source.id(), "");
        int succeeded = 0;
        for (int i = 0; i < history.length(); i++) if (history.charAt(i) == 'S') succeeded++;
        return new Health(succeeded, history.length() - succeeded, history.endsWith("FFF"));
    }

    private void record(LxSources.Source source, boolean success) {
        synchronized (STORE_LOCK) {
            String key = "health:" + source.id();
            String history = store.getString(key, "") + (success ? 'S' : 'F');
            store.edit().putString(key, history.substring(Math.max(0, history.length() - 10))).apply();
        }
    }

    private boolean negative(Catalog.Track track, String configuration) {
        String value = store.getString(negativeKey(track), "");
        int separator = value.indexOf(':');
        if (separator < 0 || !value.substring(separator + 1).equals(NEGATIVE_CACHE_REVISION + configuration.hashCode())) return false;
        try { return Long.parseLong(value.substring(0, separator)) > System.currentTimeMillis(); }
        catch (NumberFormatException malformed) { return false; }
    }

    private static String negativeKey(Catalog.Track track) { return "missing:" + LxSources.upstream(track); }
    private static String positiveKey(Session session) {
        return "route:" + session.quality.name() + ":" + LxSources.upstream(session.original);
    }

    private static Route readRoute(String json) {
        try {
            JSONObject item = new JSONObject(json);
            Tier tier = Tier.valueOf(item.getString("tier"));
            if (tier == Tier.DIRECT) return null;
            return new Route(tier, Catalog.Track.from(item.getJSONObject("track")), item.optString("source"));
        } catch (JSONException | IllegalArgumentException malformed) { return null; }
    }

    private static LxSources.Source find(Session session, String id) {
        for (LxSources.Source source : session.installed) if (source.id().equals(id)) return source;
        return null;
    }

    private static boolean canMatch(Catalog.Track track) {
        return track.duration() > 0 && !title(track.title()).isEmpty() && !artist(track.artist()).isEmpty();
    }

    static boolean matches(Catalog.Track original, Catalog.Track candidate) {
        if (original.duration() <= 0 || candidate.duration() <= 0
                || Math.abs(original.duration() - candidate.duration()) > 5_000) return false;
        if (Catalog.sameRecording(original, candidate)) return true;
        String title = title(original.title());
        String candidateTitle = title(candidate.title());
        boolean titleMatched = !title.isEmpty() && (title.equals(candidateTitle)
                || baseTitle(original.title()).equals(baseTitle(candidate.title())));
        if (!titleMatched) return false;
        String artist = artist(original.artist());
        String candidateArtist = artist(candidate.artist());
        return !artist.isEmpty() && (artist.equals(candidateArtist)
                || baseArtist(original.artist()).equals(baseArtist(candidate.artist())));
    }

    private static String normalized(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).trim();
    }

    private static String titleForSearch(String value) {
        String title = normalized(value);
        String stripped = VERSION.matcher(title).replaceFirst("").trim();
        while (!stripped.equals(title)) {
            title = stripped;
            stripped = VERSION.matcher(title).replaceFirst("").trim();
        }
        return title;
    }

    private static String searchTitle(String value) {
        String title = titleForSearch(value);
        while (true) {
            var matcher = TRAILING_PARENS.matcher(title);
            if (!matcher.find()) break;
            String inside = matcher.group(1);
            String before = title.substring(0, matcher.start()).trim();
            if (before.isEmpty() || EDITION_TAG.matcher(inside).find()) break;
            title = before;
        }
        return title;
    }

    private static String title(String value) { return titleForSearch(value).replaceAll("[^\\p{L}\\p{N}]+", ""); }

    private static String baseTitle(String value) { return searchTitle(value).replaceAll("[^\\p{L}\\p{N}]+", ""); }

    private static String artist(String value) {
        List<String> names = new ArrayList<>();
        for (String name : normalized(value).split("[/、,;&]+")) {
            String key = name.replaceAll("[^\\p{L}\\p{N}]+", "");
            if (!key.isEmpty()) names.add(key);
        }
        names.sort(Comparator.naturalOrder());
        return String.join("/", names);
    }

    private static String baseArtist(String value) {
        List<String> names = new ArrayList<>();
        for (String name : normalized(value).split("[/、,;&]+")) {
            String primary = name.replaceAll("[\\[(][^\\])]*[\\])]", "").replaceAll("[^\\p{L}\\p{N}]+", "");
            if (primary.isEmpty()) primary = name.replaceAll("[^\\p{L}\\p{N}]+", "");
            if (!primary.isEmpty()) names.add(primary);
        }
        names.sort(Comparator.naturalOrder());
        return String.join("/", names);
    }
}
