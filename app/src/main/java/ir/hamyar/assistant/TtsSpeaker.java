package ir.hamyar.assistant;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Speaks replies with cloud TTS (chunked, streamed to MediaPlayer) and automatically
 * falls back to the phone's built-in Persian TextToSpeech engine when the cloud fails.
 * Every callback is delivered on the main thread.
 */
public class TtsSpeaker {

    public interface Callback {
        void onDone();

        void onNotice(String message);
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final AudioManager audioManager;

    private int gen = 0;
    private boolean released = false;
    private boolean speaking = false;
    private boolean playedAny = false;

    private Callback activeCb;
    private List<String> chunks = new ArrayList<>();
    private int chunkIndex = 0;
    private String fullText = "";
    private String baseUrl;
    private String apiKey;
    private String model;
    private String voice;
    private String lang;

    private MediaPlayer player;
    private File currentFile;
    // Kept as Object so older Android versions (API 23-25) never need to resolve the API 26 class.
    private Object focusRequest;
    private final AudioManager.OnAudioFocusChangeListener focusListener = new AudioManager.OnAudioFocusChangeListener() {
        @Override
        public void onAudioFocusChange(int focusChange) {
            if (focusChange == AudioManager.AUDIOFOCUS_LOSS || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (speaking && activeCb != null && gen != 0) {
                            int g = gen;
                            releasePlayer();
                            if (systemTts != null) {
                                try {
                                    systemTts.stop();
                                } catch (Exception ignored) {
                                }
                            }
                            finish(g);
                        }
                    }
                });
            }
        }
    };

    // System TTS fallback
    private TextToSpeech systemTts;
    private boolean systemTtsInitDone = false;
    private boolean systemTtsAvailable = false;
    private String pendingSystemText;
    private int pendingSystemGen = -1;
    private boolean systemBusy = false;

    public TtsSpeaker(Context context) {
        this.context = context.getApplicationContext();
        this.audioManager = (AudioManager) this.context.getSystemService(Context.AUDIO_SERVICE);
    }

    public boolean isSpeaking() {
        return speaking;
    }

    /** Chooses Persian or English TTS voice for live translation mode based on the script. */
    public static String detectLang(String text, String fallback) {
        if (text == null) {
            return fallback;
        }
        int fa = 0;
        int en = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u0600' && c <= '\u06FF') {
                fa++;
            } else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                en++;
            }
        }
        if (en > fa * 2 && en > 3) {
            return "en-US";
        }
        if (fa > 0) {
            return "fa-IR";
        }
        return fallback;
    }

    public void speak(final String text, String baseUrl, String apiKey, String model, String voice, String lang,
                      Callback callback) {
        if (released) {
            return;
        }
        stopInternal(false);
        final int myGen = ++gen;
        final String clean = TextUtil.speechClean(text);
        if (clean.isEmpty()) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (myGen == gen && callback != null) {
                        callback.onDone();
                    }
                }
            });
            return;
        }
        this.activeCb = callback;
        this.fullText = clean;
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model == null ? "" : model.trim();
        this.voice = voice;
        this.lang = lang;
        if (this.model.isEmpty() || apiKey == null || apiKey.trim().isEmpty()) {
            fallbackToSystem(myGen, clean);
            return;
        }
        this.chunks = TextUtil.splitForSpeech(clean, 600);
        this.chunkIndex = 0;
        this.playedAny = false;
        this.speaking = true;
        synthesizeAndPlayNext(myGen);
    }

    /** Stops speech immediately; the pending callback is NOT invoked. */
    public void stop() {
        stopInternal(true);
    }

    private void stopInternal(boolean invalidate) {
        if (invalidate) {
            gen++;
        }
        activeCb = null;
        pendingSystemText = null;
        pendingSystemGen = -1;
        speaking = false;
        systemBusy = false;
        releasePlayer();
        abandonFocus();
        if (systemTts != null) {
            try {
                systemTts.stop();
            } catch (Exception ignored) {
            }
        }
    }

    public void shutdown() {
        stopInternal(true);
        released = true;
        try {
            io.shutdownNow();
        } catch (Exception ignored) {
        }
        if (systemTts != null) {
            try {
                systemTts.shutdown();
            } catch (Exception ignored) {
            }
            systemTts = null;
        }
    }

    private void synthesizeAndPlayNext(final int myGen) {
        if (myGen != gen) {
            return;
        }
        if (chunkIndex >= chunks.size()) {
            finish(myGen);
            return;
        }
        final String chunk = chunks.get(chunkIndex);
        final String ext = AiClient.speechFileExtension(baseUrl, model);
        final File out = new File(context.getCacheDir(), "tts_" + myGen + "_" + chunkIndex + ext);
        //noinspection ResultOfMethodCallIgnored
        out.delete();
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    AiClient.synthesize(baseUrl, apiKey, model, voice, lang, chunk, out);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (myGen != gen) {
                                //noinspection ResultOfMethodCallIgnored
                                out.delete();
                                return;
                            }
                            if (chunkIndex == 0) {
                                requestFocus();
                            }
                            playFile(out, myGen);
                        }
                    });
                } catch (final AiClient.ApiException e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (myGen != gen) {
                                return;
                            }
                            if (!playedAny && chunkIndex == 0) {
                                fallbackToSystem(myGen, fullText);
                            } else {
                                finish(myGen);
                            }
                        }
                    });
                } catch (Exception e) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (myGen != gen) {
                                return;
                            }
                            if (!playedAny && chunkIndex == 0) {
                                fallbackToSystem(myGen, fullText);
                            } else {
                                finish(myGen);
                            }
                        }
                    });
                }
            }
        });
    }

    private void playFile(final File file, final int myGen) {
        if (myGen != gen) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            return;
        }
        try {
            final MediaPlayer mp = new MediaPlayer();
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            mp.setAudioAttributes(attrs);
            mp.setDataSource(file.getAbsolutePath());
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer p) {
                    if (myGen != gen) {
                        // Release only this stale player, never the current one belonging to a newer utterance.
                        if (player == p) {
                            player = null;
                        }
                        p.release();
                        //noinspection ResultOfMethodCallIgnored
                        file.delete();
                        return;
                    }
                    requestFocus();
                    p.start();
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer p) {
                    p.release();
                    if (player == p) {
                        player = null;
                    }
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                    if (currentFile == file) {
                        currentFile = null;
                    }
                    playedAny = true;
                    if (myGen != gen) {
                        return;
                    }
                    chunkIndex++;
                    synthesizeAndPlayNext(myGen);
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer p, int what, int extra) {
                    p.release();
                    if (player == p) {
                        player = null;
                    }
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                    if (myGen == gen) {
                        if (!playedAny) {
                            fallbackToSystem(myGen, fullText);
                        } else {
                            finish(myGen);
                        }
                    }
                    return true;
                }
            });
            player = mp;
            currentFile = file;
            mp.prepareAsync();
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            if (myGen == gen) {
                if (!playedAny) {
                    fallbackToSystem(myGen, fullText);
                } else {
                    finish(myGen);
                }
            }
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try {
                if (player.isPlaying()) {
                    player.stop();
                }
            } catch (Exception ignored) {
            }
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        if (currentFile != null) {
            //noinspection ResultOfMethodCallIgnored
            currentFile.delete();
            currentFile = null;
        }
    }

    // ------------------------------------------------------------------
    // System TTS fallback
    // ------------------------------------------------------------------

    private void fallbackToSystem(final int myGen, String text) {
        if (myGen != gen) {
            return;
        }
        final String clean = TextUtil.truncate(text, 3500);
        if (activeCb != null) {
            activeCb.onNotice("🔇 صدای ابری در دسترس نبود؛ از صدای فارسی سیستم استفاده می‌شود.");
        }
        if (systemTtsAvailable && systemTts != null) {
            speakWithSystem(myGen, clean);
            return;
        }
        pendingSystemText = clean;
        pendingSystemGen = myGen;
        if (systemTts == null && !systemTtsInitDone) {
            try {
                systemTts = new TextToSpeech(context, new TextToSpeech.OnInitListener() {
                    @Override
                    public void onInit(int status) {
                        systemTtsInitDone = true;
                        if (status == TextToSpeech.SUCCESS && systemTts != null) {
                            try {
                                int res = systemTts.setLanguage(new Locale("fa", "IR"));
                                systemTtsAvailable = res >= TextToSpeech.LANG_AVAILABLE;
                                if (!systemTtsAvailable) {
                                    int res2 = systemTts.setLanguage(new Locale("fa"));
                                    systemTtsAvailable = res2 >= TextToSpeech.LANG_AVAILABLE;
                                    if (!systemTtsAvailable) {
                                        // back to fa-IR if it was at least available
                                        systemTts.setLanguage(new Locale("fa", "IR"));
                                    }
                                }
                            } catch (Exception e) {
                                systemTtsAvailable = false;
                            }
                            if (systemTtsAvailable) {
                                systemTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                                    @Override
                                    public void onStart(String utteranceId) {
                                    }

                                    @Override
                                    public void onDone(final String utteranceId) {
                                        main.post(new Runnable() {
                                            @Override
                                            public void run() {
                                                if (utteranceId != null && utteranceId.startsWith("hamyar-" + gen + "-")) {
                                                    finish(gen);
                                                }
                                            }
                                        });
                                    }

                                    @Override
                                    public void onError(final String utteranceId) {
                                        main.post(new Runnable() {
                                            @Override
                                            public void run() {
                                                if (utteranceId != null && utteranceId.startsWith("hamyar-" + gen + "-")) {
                                                    finish(gen);
                                                }
                                            }
                                        });
                                    }
                                });
                            }
                        } else {
                            systemTtsAvailable = false;
                        }
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                if (systemTtsAvailable && pendingSystemText != null && pendingSystemGen == gen) {
                                    final String t = pendingSystemText;
                                    final int g = pendingSystemGen;
                                    pendingSystemText = null;
                                    pendingSystemGen = -1;
                                    speakWithSystem(g, t);
                                } else if (pendingSystemText != null && pendingSystemGen == gen) {
                                    pendingSystemText = null;
                                    pendingSystemGen = -1;
                                    if (activeCb != null) {
                                        activeCb.onNotice("🔇 صدای فارسی روی این گوشی نصب نیست؛ پاسخ به‌صورت متنی نمایش داده شد.");
                                    }
                                    finish(gen);
                                }
                            }
                        });
                    }
                });
            } catch (Exception e) {
                systemTtsInitDone = true;
                systemTtsAvailable = false;
                if (activeCb != null) {
                    activeCb.onNotice("🔇 صدای فارسی روی این گوشی در دسترس نیست؛ پاسخ به‌صورت متنی نمایش داده شد.");
                }
                finish(gen);
            }
        } else if (systemTtsInitDone && !systemTtsAvailable) {
            pendingSystemText = null;
            pendingSystemGen = -1;
            if (activeCb != null) {
                activeCb.onNotice("🔇 صدای فارسی روی این گوشی در دسترس نیست؛ پاسخ به‌صورت متنی نمایش داده شد.");
            }
            finish(gen);
        }
    }

    private void speakWithSystem(int myGen, String text) {
        if (myGen != gen || systemTts == null) {
            return;
        }
        try {
            requestFocus();
            speaking = true;
            systemBusy = true;
            systemTts.setSpeechRate(1.0f);
            systemTts.setPitch(1.0f);
            int r = systemTts.speak(text, TextToSpeech.QUEUE_FLUSH, new Bundle(), "hamyar-" + myGen + "-" + System.nanoTime());
            if (r == TextToSpeech.ERROR) {
                systemBusy = false;
                if (activeCb != null) {
                    activeCb.onNotice("🔇 پخش صدای سیستم ممکن نشد؛ پاسخ به‌صورت متنی نمایش داده شد.");
                }
                finish(myGen);
            }
        } catch (Exception e) {
            systemBusy = false;
            finish(myGen);
        }
    }

    /** Ends the current utterance (cloud or system), abandons audio focus and notifies the callback. */
    private void finish(final int myGen) {
        if (myGen != gen) {
            return;
        }
        releasePlayer();
        abandonFocus();
        speaking = false;
        systemBusy = false;
        final Callback cb = activeCb;
        activeCb = null;
        // Bump the generation so late network/player callbacks from this utterance are ignored.
        int nextGen = myGen + 1;
        gen = nextGen;
        if (cb != null) {
            cb.onDone();
        }
    }

    private AudioAttributes audioAttributes() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
    }

    private void requestFocus() {
        if (audioManager == null) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(audioAttributes())
                        .setWillPauseWhenDucked(false)
                        .setOnAudioFocusChangeListener(focusListener)
                        .build();
                focusRequest = req;
                audioManager.requestAudioFocus(req);
            } else {
                audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
            }
        } catch (Exception ignored) {
        }
    }

    private void abandonFocus() {
        if (audioManager == null) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                if (focusRequest instanceof AudioFocusRequest) {
                    audioManager.abandonAudioFocusRequest((AudioFocusRequest) focusRequest);
                    focusRequest = null;
                }
            } else {
                audioManager.abandonAudioFocus(focusListener);
            }
        } catch (Exception ignored) {
        }
    }
}
