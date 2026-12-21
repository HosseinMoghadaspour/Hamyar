package ir.hamyar.assistant;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;

/**
 * Offline-first speech recognition using Android's built-in SpeechRecognizer.
 * Tries fa-IR offline first and retries with "fa" if the engine rejects the locale.
 * Feeds recognized text to OfflineCommands.
 */
public class OfflineSpeechHelper {

    public interface Listener {
        void onPartial(String text);

        void onResult(String text);

        void onError(String message);
    }

    private final Context context;
    private SpeechRecognizer recognizer;
    private Listener listener;
    private boolean active = false;
    private int attempt = 0;

    public OfflineSpeechHelper(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean start(Listener l) {
        listener = l;
        attempt = 0;
        return startAttempt("fa-IR");
    }

    private boolean startAttempt(String language) {
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                return false;
            }
            destroyRecognizerOnly();
            recognizer = SpeechRecognizer.createSpeechRecognizer(context);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                }

                @Override
                public void onBeginningOfSpeech() {
                }

                @Override
                public void onRmsChanged(float rmsdB) {
                }

                @Override
                public void onBufferReceived(byte[] buffer) {
                }

                @Override
                public void onEndOfSpeech() {
                }

                @Override
                public void onError(int error) {
                    if (attempt == 0 && isRetryable(error)) {
                        attempt = 1;
                        if (startAttempt("fa")) {
                            return;
                        }
                    }
                    Listener cb = listener;
                    String msg = errorMessage(error);
                    destroy();
                    if (cb != null) {
                        cb.onError(msg);
                    }
                }

                @Override
                public void onResults(Bundle results) {
                    Listener cb = listener;
                    ArrayList<String> list = results == null ? null
                            : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String text = (list != null && !list.isEmpty() && list.get(0) != null) ? list.get(0) : "";
                    destroy();
                    if (cb != null) {
                        cb.onResult(text);
                    }
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    Listener cb = listener;
                    if (cb == null || partialResults == null) {
                        return;
                    }
                    ArrayList<String> list = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty() && list.get(0) != null) {
                        cb.onPartial(list.get(0));
                    }
                }

                @Override
                public void onEvent(int eventType, Bundle params) {
                }
            });
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, language);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "fa-IR");
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
            recognizer.startListening(i);
            active = true;
            return true;
        } catch (Throwable t) {
            destroyRecognizerOnly();
            return false;
        }
    }

    private static boolean isRetryable(int error) {
        return error == SpeechRecognizer.ERROR_NETWORK
                || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                || error == SpeechRecognizer.ERROR_SERVER
                || error == SpeechRecognizer.ERROR_CLIENT
                || error == 12; // ERROR_LANGUAGE_NOT_SUPPORTED on newer APIs
    }

    private static String errorMessage(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "چیزی نشنیدم. دوباره امتحان کن.";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "اجازه‌ی میکروفون داده نشده است.";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER:
                return "تشخیص گفتار آفلاین روی این گوشی آماده نیست (بسته‌ی زبان فارسی آفلاین نصب نیست)؛ متن دستور را بنویس یا اینترنت را وصل کن.";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "تشخیص‌دهنده‌ی گفتار مشغول است؛ کمی بعد دوباره امتحان کن.";
            default:
                return "تشخیص گفتار آفلاین ممکن نشد. متن دستور را بنویس یا اینترنت را وصل کن.";
        }
    }

    public boolean isActive() {
        return active;
    }

    public void stop() {
        if (!active || recognizer == null) {
            return;
        }
        try {
            recognizer.stopListening();
        } catch (Exception ignored) {
        }
    }

    public void cancel() {
        destroy();
    }

    private void destroy() {
        active = false;
        listener = null;
        destroyRecognizerOnly();
    }

    private void destroyRecognizerOnly() {
        SpeechRecognizer r = recognizer;
        recognizer = null;
        if (r != null) {
            try {
                r.cancel();
            } catch (Exception ignored) {
            }
            try {
                r.destroy();
            } catch (Exception ignored) {
            }
        }
    }
}
