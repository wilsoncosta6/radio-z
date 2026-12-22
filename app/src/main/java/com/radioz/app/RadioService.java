package com.radioz.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Rádio Z 98.6 FM, programa Frequência Verde, uso pessoal.
 *
 * As falas da Lune são conscientes do horário: manhã, tarde, noite e
 * madrugada têm aberturas, companhias, frases e identificações próprias.
 * Repertório amplo com anti-repetição forte: cada categoria é um saco
 * embaralhado sem reposição, persistido entre sessões, então nenhuma
 * fala repete enquanto houver inédita na categoria.
 *
 * A música toca no Spotify do próprio aparelho. Este serviço acompanha a
 * sessão de mídia do Spotify (faixa, duração e posição extrapolada pelo
 * relógio), e no fim da última música do bloco pausa, a Lune fala sobre
 * um fundo de rock clássico e só depois a próxima música entra limpa.
 * Nunca pausa o início da música seguinte: se a virada escapar, a Lune
 * entra no fim da próxima faixa.
 */
public class RadioService extends Service {

    public static final String ACTION_START = "com.radioz.app.START";
    public static final String ACTION_STOP = "com.radioz.app.STOP";
    public static final String PREFS = "radioz";
    public static final String PREF_FREQ = "freq";

    public static volatile boolean running = false;
    public static volatile String status = "Rádio desligada.";
    public static volatile String nowPlaying = "";

    private static final String CHANNEL_ID = "radioz";
    private static final int NOTIF_ID = 986;
    private static final long PAUSE_AT_REMAINING_MS = 450;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();

    private MediaSessionManager sessionManager;
    private ComponentName listenerComponent;
    private PowerManager.WakeLock wakeLock;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;

    private boolean speaking = false;
    private boolean openingDone = false;
    private String currentTrackKey = null;
    private int tracksInBlock = 0;
    private boolean expectNextTrack = false;
    private long lastInterventionAt = 0;

    private MediaPlayer bedPlayer;
    private MediaPlayer voicePlayer;
    private int lastBed = -1;
    private float bedVolume = 0f;

    // Grade anti-repetição: saco embaralhado de quadros.
    private final List<String> bag = new ArrayList<>();
    private String lastSegment = "";

    // Tempo de Lavras em cache (Open-Meteo, sem chave).
    private volatile List<String> weatherClips = null;
    private volatile long weatherFetchedAt = 0;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            try { onTick(); } catch (Exception ignored) { }
            handler.postDelayed(this, speaking ? 400 : 150);
        }
    };

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopRadio();
            return START_NOT_STICKY;
        }
        startRadio();
        return START_STICKY;
    }

    private void startRadio() {
        if (running) return;
        running = true;
        sessionManager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
        listenerComponent = new ComponentName(this, MediaListener.class);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RadioZ:programacao");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();

        createChannel();
        startForeground(NOTIF_ID, buildNotification("Procurando o Spotify..."));
        status = "Ligada. Procurando o Spotify...";
        fetchWeatherAsync();
        handler.post(tick);
    }

    private void stopRadio() {
        running = false;
        speaking = false;
        handler.removeCallbacks(tick);
        stopPlayers();
        abandonFocus();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        status = "Rádio desligada.";
        nowPlaying = "";
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacks(tick);
        stopPlayers();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    // ------------------------------------------------------------- Spotify

    private MediaController findSpotify() {
        List<MediaController> controllers;
        try {
            controllers = sessionManager.getActiveSessions(listenerComponent);
        } catch (SecurityException e) {
            status = "Falta a permissão de acesso a notificações para enxergar o Spotify.";
            return null;
        }
        MediaController fallback = null;
        for (MediaController c : controllers) {
            if ("com.spotify.music".equals(c.getPackageName())) return c;
            if (fallback == null && c.getMetadata() != null) fallback = c;
        }
        return fallback;
    }

    private int freq() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        return p.getInt(PREF_FREQ, 2);
    }

    private void onTick() {
        if (!running || speaking) return;
        MediaController controller = findSpotify();
        if (controller == null) {
            if (!status.startsWith("Falta")) {
                status = "Aguardando o Spotify. Abra o Spotify e toque sua playlist da Rádio Z.";
            }
            updateNotification("Aguardando o Spotify");
            return;
        }
        MediaMetadata meta = controller.getMetadata();
        PlaybackState state = controller.getPlaybackState();
        if (meta == null || state == null) {
            status = "Aguardando o Spotify tocar alguma música.";
            return;
        }
        String title = meta.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST);
        long duration = meta.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (title == null) title = "";
        if (artist == null) artist = "";
        nowPlaying = artist.isEmpty() ? title : title + " - " + artist;

        boolean playing = state.getState() == PlaybackState.STATE_PLAYING;
        String key = controller.getPackageName() + "|" + title + "|" + artist + "|" + duration;

        if (!key.equals(currentTrackKey)) {
            boolean first = currentTrackKey == null;
            currentTrackKey = key;
            if (first || expectNextTrack) {
                tracksInBlock = 1;
                expectNextTrack = false;
            } else if (tracksInBlock >= freq()) {
                // A virada escapou e a próxima já começou: nunca pausar o
                // início dela. A Lune entra no fim desta faixa.
                tracksInBlock = freq();
            } else {
                tracksInBlock++;
            }
        }

        if (!playing) {
            status = "Spotify pausado. A Lune espera você dar play.";
            updateNotification("Spotify pausado");
            return;
        }

        // Posição extrapolada pelo relógio: o Spotify congela a posição
        // no instante da última mudança de estado.
        long position = state.getPosition();
        float speed = state.getPlaybackSpeed();
        if (speed <= 0) speed = 1f;
        long elapsed = SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime();
        if (elapsed > 0) position += (long) (elapsed * speed);
        long remaining = duration - position;

        int f = freq();
        status = "Tocando. Bloco: música " + Math.min(tracksInBlock, f) + " de " + f
                + (f == 1 ? " - a Lune entra no fim de cada música." : " - a Lune entra no fim do bloco.");
        updateNotification(nowPlaying);

        if (duration > 0 && tracksInBlock >= f
                && remaining <= PAUSE_AT_REMAINING_MS && remaining > -1500
                && System.currentTimeMillis() - lastInterventionAt > 20000) {
            intervene(controller);
        }
    }

    // ------------------------------------------------------------- virada

    private void intervene(MediaController controller) {
        speaking = true;
        lastInterventionAt = System.currentTimeMillis();
        status = "Lune no ar.";
        updateNotification("Lune no ar - Rádio Z 98.6 FM");
        try {
            controller.getTransportControls().pause();
        } catch (Exception ignored) { }

        List<String> clips = buildSegment();
        handler.postDelayed(() -> {
            requestFocus();
            startBed();
            playClips(clips, 0, () -> {
                fadeBedOut(() -> {
                    abandonFocus();
                    try {
                        controller.getTransportControls().skipToNext();
                    } catch (Exception ignored) { }
                    handler.postDelayed(() -> {
                        try { controller.getTransportControls().play(); }
                        catch (Exception ignored) { }
                        expectNextTrack = true;
                        tracksInBlock = 0;
                        speaking = false;
                        status = "Tocando.";
                    }, 400);
                });
            });
        }, 300);
    }

    private void requestFocus() {
        if (audioManager == null) return;
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs)
                .build();
        audioManager.requestAudioFocus(focusRequest);
    }

    private void abandonFocus() {
        if (audioManager != null && focusRequest != null) {
            audioManager.abandonAudioFocusRequest(focusRequest);
        }
    }

    // ------------------------------------------------------------- grade

    private List<String> buildSegment() {
        List<String> clips = new ArrayList<>();
        if (!openingDone) {
            openingDone = true;
            clips.add(pickClip("abertura2-" + periodo(), aberturaCount()));
            clips.addAll(hourClips(true));
            clips.add(voltaClip());
            return clips;
        }
        String segment = nextSegment();
        switch (segment) {
            case "hora":
                clips.addAll(hourClips(random.nextInt(3) == 0));
                break;
            case "tempo":
                if (weatherClips != null && System.currentTimeMillis() - weatherFetchedAt < 45 * 60 * 1000L) {
                    clips.addAll(weatherClips);
                } else {
                    fetchWeatherAsync();
                    clips.add(companhiaClip());
                }
                break;
            case "horoscopo":
                clips.add("voice/horoscopo-intro-capricornio.mp3");
                clips.add(pickClip("horoscopo-completo", 7));
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putString("horoscopoDia", todayKey()).apply();
                break;
            case "curiosidade":
                clips.add(pickClip("curio-geral", 80));
                break;
            case "curiosidade-rock":
                clips.add(pickClip("curio-rock", 60));
                break;
            case "rock-dia":
                clips.add(pickClip("rock-dia", 40));
                break;
            case "frase":
                clips.add(fraseClip());
                break;
            case "id":
                clips.add(idClip());
                clips.add(companhiaClip());
                break;
            default:
                clips.add(companhiaClip());
                break;
        }
        // Volta variada, sem repetir enquanto houver inédita.
        if (random.nextInt(4) != 0) clips.add(voltaClip());
        return clips;
    }

    private int aberturaCount() {
        return periodo().equals("madrugada") ? 4 : 6;
    }

    /** Período do dia para as falas da Lune. */
    private String periodo() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h < 5) return "madrugada";
        if (h < 12) return "manha";
        if (h < 18) return "tarde";
        return "noite";
    }

    private boolean noiteOuMadrugada() {
        String p = periodo();
        return p.equals("noite") || p.equals("madrugada");
    }

    /**
     * Anti-repetição forte: cada categoria é um saco embaralhado sem
     * reposição, persistido em SharedPreferences. Nenhuma fala repete
     * enquanto houver inédita; ao esvaziar, reembaralha evitando começar
     * pela última tocada. Vale entre sessões e reinícios do app.
     */
    private String pickClip(String base, int count) {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String key = "bag_" + base;
        String saved = prefs.getString(key, "");
        List<Integer> bagIdx = new ArrayList<>();
        if (saved != null && !saved.isEmpty()) {
            for (String part : saved.split(",")) {
                try {
                    int v = Integer.parseInt(part.trim());
                    if (v >= 0 && v < count) bagIdx.add(v);
                } catch (NumberFormatException ignored) { }
            }
        }
        if (bagIdx.isEmpty()) {
            int last = prefs.getInt("last_" + base, -1);
            for (int i = 0; i < count; i++) bagIdx.add(i);
            Collections.shuffle(bagIdx, random);
            if (count > 1 && bagIdx.get(0) == last) {
                Collections.swap(bagIdx, 0, 1 + random.nextInt(count - 1));
            }
        }
        int idx = bagIdx.remove(0);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bagIdx.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(bagIdx.get(i));
        }
        prefs.edit().putString(key, sb.toString())
                .putInt("last_" + base, idx).apply();
        return "voice/" + base + "-" + idx + ".mp3";
    }

    /** Companhia do período mais as neutras, sem repetição. */
    private String companhiaClip() {
        String p = periodo();
        // Alterna entre o saco do período e o saco neutro.
        if (random.nextBoolean()) {
            int count = p.equals("madrugada") ? 16 : 24;
            return pickClip("comp-" + p, count);
        }
        return pickClip("comp-neutra", 24);
    }

    /** Frase do período, sem repetição. */
    private String fraseClip() {
        String p = periodo();
        int count = p.equals("madrugada") ? 12 : 16;
        return pickClip("frase2-" + p, count);
    }

    /** Identificação curta, sem repetição. */
    private String idClip() {
        return pickClip("id2-meio", 16);
    }

    /** Volta para a música, sem repetição. */
    private String voltaClip() {
        if (random.nextInt(4) == 0) return pickClip("id2-saida", 12);
        return pickClip("volta2", 32);
    }

    private String nextSegment() {
        if (bag.isEmpty()) {
            bag.addAll(Arrays.asList(
                    "hora", "companhia", "curiosidade", "frase",
                    "companhia", "tempo", "curiosidade-rock", "id",
                    "hora", "companhia", "frase", "curiosidade",
                    "rock-dia", "companhia", "curiosidade-rock", "tempo"));
            String horoDia = getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getString("horoscopoDia", "");
            if (!todayKey().equals(horoDia)) bag.add("horoscopo");
            Collections.shuffle(bag, random);
        }
        String s = bag.remove(0);
        if (s.equals(lastSegment) && !bag.isEmpty()) {
            bag.add(s);
            s = bag.remove(0);
        }
        lastSegment = s;
        return s;
    }

    private String todayKey() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.YEAR) + "-" + c.get(Calendar.DAY_OF_YEAR);
    }

    /** Hora falada variando formato, sempre no feminino. */
    private List<String> hourClips(boolean fullId) {
        Calendar c = Calendar.getInstance();
        int h = c.get(Calendar.HOUR_OF_DAY);
        int m = c.get(Calendar.MINUTE);
        List<String> clips = new ArrayList<>();
        if (fullId) {
            clips.add("voice/vinheta-" + "abc".charAt(random.nextInt(3)) + ".mp3");
        } else if (random.nextInt(6) != 0) {
            clips.add("voice/hora-curta-" + "abcde".charAt(random.nextInt(5)) + ".mp3");
        }
        if (m == 0) {
            if (h == 9) clips.add("voice/nove-ponto.mp3");
            else if (h == 10) clips.add("voice/dez-ponto.mp3");
            else {
                clips.add("voice/" + hourClip(h) + ".mp3");
                clips.add(h <= 1 ? "voice/hora-em-ponto.mp3" : "voice/em-ponto.mp3");
            }
        } else if ((h == 9 || h == 10) && (m == 9 || m == 10)) {
            clips.add("voice/hora-" + h + "-" + m + ".mp3");
        } else if (m == 9 || m == 10) {
            clips.add("voice/" + hourClip(h) + ".mp3");
            clips.add("voice/e-num-" + m + ".mp3");
        } else {
            clips.add("voice/hora-e-" + h + ".mp3");
            clips.add("voice/num-" + m + ".mp3");
        }
        return clips;
    }

    private String hourClip(int h) {
        if (h == 1) return "num-fem-1";
        if (h == 2) return "num-fem-2";
        if (h == 21) return "num-fem-21";
        if (h == 22) return "num-fem-22";
        return "num-" + h;
    }

    // ------------------------------------------------------------- tempo

    private void fetchWeatherAsync() {
        new Thread(() -> {
            try {
                String url = "https://api.open-meteo.com/v1/forecast?latitude=-21.2459"
                        + "&longitude=-44.9998&current=temperature_2m,weather_code"
                        + "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                        + "&timezone=America%2FSao_Paulo&forecast_days=1";
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(conn.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line);
                }
                JSONObject root = new JSONObject(sb.toString());
                JSONObject current = root.getJSONObject("current");
                int temp = (int) Math.round(current.getDouble("temperature_2m"));
                int code = current.getInt("weather_code");
                JSONObject daily = root.getJSONObject("daily");
                int high = (int) Math.round(daily.getJSONArray("temperature_2m_max").getDouble(0));
                int low = (int) Math.round(daily.getJSONArray("temperature_2m_min").getDouble(0));
                JSONArray rainArr = daily.optJSONArray("precipitation_probability_max");
                int rain = rainArr != null && !rainArr.isNull(0) ? rainArr.getInt(0) : -1;
                weatherClips = weatherPlan(temp, code, high, low, rain);
                weatherFetchedAt = System.currentTimeMillis();
            } catch (Exception ignored) {
                // Sem internet, o quadro do tempo vira companhia.
            }
        }).start();
    }

    private List<String> weatherPlan(int temp, int code, int high, int low, int rain) {
        if (temp < 0 || temp > 59) return null;
        String slug = conditionSlug(code);
        List<String> clips = new ArrayList<>();
        clips.add("voice/tempo-intro.mp3");
        if (temp == 9 || temp == 10) {
            clips.add("voice/tempo-num-" + temp + ".mp3");
            clips.add("voice/tempo-cond2-" + slug + ".mp3");
        } else {
            clips.add("voice/num-" + temp + ".mp3");
            clips.add("voice/tempo-cond-" + slug + ".mp3");
        }
        if (high >= 0 && high <= 59 && low >= 0 && low <= 59
                && high != 9 && high != 10 && low != 9 && low != 10) {
            clips.add("voice/tempo-max-chega.mp3");
            clips.add("voice/num-" + high + ".mp3");
            clips.add("voice/tempo-min-fica.mp3");
            clips.add("voice/num-" + low + ".mp3");
        }
        if (rain >= 0) {
            int bucket = rain < 15 ? 0 : rain < 40 ? 1 : rain < 70 ? 2 : 3;
            clips.add("voice/chuva-" + bucket + ".mp3");
        }
        return clips;
    }

    private String conditionSlug(int code) {
        if (code == 0) return "ceu-limpo";
        if (code == 1) return "predominantemente-limpo";
        if (code == 2) return "parcialmente-nublado";
        if (code == 3) return "nublado";
        if (code == 45 || code == 48) return "neblina";
        if (code == 51) return "garoa-fraca";
        if (code == 53) return "garoa";
        if (code == 55 || code == 56 || code == 57) return "garoa-forte";
        if (code == 61 || code == 66) return "chuva-fraca";
        if (code == 63) return "chuva";
        if (code == 65 || code == 67) return "chuva-forte";
        if (code >= 80 && code <= 82) return "pancadas";
        if (code >= 95) return "trovoadas";
        return "tempo-variavel";
    }

    // ------------------------------------------------------------- áudio

    private void startBed() {
        stopBed();
        int bed;
        do { bed = 1 + random.nextInt(6); } while (bed == lastBed);
        lastBed = bed;
        try {
            bedPlayer = new MediaPlayer();
            AssetFileDescriptor afd = getAssets().openFd("bed/bed-rock-" + bed + ".mp3");
            bedPlayer.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            bedPlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            bedPlayer.setLooping(true);
            bedVolume = 0f;
            bedPlayer.setVolume(0f, 0f);
            bedPlayer.prepare();
            bedPlayer.start();
            rampBed(0.14f, 700);
        } catch (Exception ignored) {
            stopBed();
        }
    }

    private void rampBed(float target, long durationMs) {
        final float from = bedVolume;
        final long start = SystemClock.elapsedRealtime();
        Handler h = handler;
        Runnable step = new Runnable() {
            @Override public void run() {
                if (bedPlayer == null) return;
                float t = Math.min(1f, (SystemClock.elapsedRealtime() - start) / (float) durationMs);
                bedVolume = from + (target - from) * t;
                try { bedPlayer.setVolume(bedVolume, bedVolume); } catch (Exception ignored) { }
                if (t < 1f) h.postDelayed(this, 40);
            }
        };
        h.post(step);
    }

    private void fadeBedOut(Runnable done) {
        rampBed(0f, 600);
        handler.postDelayed(() -> { stopBed(); done.run(); }, 650);
    }

    private void stopBed() {
        if (bedPlayer != null) {
            try { bedPlayer.stop(); } catch (Exception ignored) { }
            bedPlayer.release();
            bedPlayer = null;
        }
    }

    private void playClips(List<String> clips, int index, Runnable done) {
        if (!running) { done.run(); return; }
        if (index >= clips.size()) { done.run(); return; }
        try {
            voicePlayer = new MediaPlayer();
            AssetFileDescriptor afd = getAssets().openFd(clips.get(index));
            voicePlayer.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            voicePlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            voicePlayer.setOnCompletionListener(mp -> {
                mp.release();
                if (voicePlayer == mp) voicePlayer = null;
                handler.postDelayed(() -> playClips(clips, index + 1, done), 160);
            });
            voicePlayer.setOnErrorListener((mp, what, extra) -> {
                mp.release();
                if (voicePlayer == mp) voicePlayer = null;
                handler.postDelayed(() -> playClips(clips, index + 1, done), 60);
                return true;
            });
            voicePlayer.prepare();
            // Ducking: o fundo abaixa sob a voz da Lune.
            rampBed(0.09f, 300);
            voicePlayer.start();
        } catch (Exception e) {
            handler.postDelayed(() -> playClips(clips, index + 1, done), 60);
        }
    }

    private void stopPlayers() {
        stopBed();
        if (voicePlayer != null) {
            try { voicePlayer.stop(); } catch (Exception ignored) { }
            voicePlayer.release();
            voicePlayer = null;
        }
    }

    // ------------------------------------------------------------- notificação

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Rádio Z no ar", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("A Lune entre os blocos da sua playlist.");
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, RadioService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Rádio Z 98.6 FM")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_pause, "Desligar", stopPi).build())
                .setOngoing(true)
                .build();
    }

    private String lastNotifText = "";
    private void updateNotification(String text) {
        if (text == null || text.equals(lastNotifText)) return;
        lastNotifText = text;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.notify(NOTIF_ID, buildNotification(text));
    }
}
