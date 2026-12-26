package ir.hamyar.assistant;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Base64;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Share target: receive text/images from any app (or selected text via PROCESS_TEXT), ask the AI
 * about it (vision for images) and read the answer aloud. The exchange is saved in chat history.
 */
public class ShareActivity extends Activity {

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private AppPrefs prefs;
    private ChatStore store;
    private TtsSpeaker tts;

    private ImageView imagePreview;
    private TextView textPreview;
    private EditText promptInput;
    private TextView sendBtn;
    private TextView statusText;
    private TextView answerView;

    private Uri imageUri;
    private String sharedText;
    private boolean sending = false;
    private boolean destroyed = false;
    private String lastPromptUsed = "";

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(Ui.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.setupWindow(this);
        setContentView(R.layout.activity_share);
        FontHelper.apply(findViewById(R.id.shareRoot));
        Ui.applyTheme(findViewById(R.id.shareRoot));

        prefs = AppPrefs.get(this);
        store = new ChatStore(this);
        tts = new TtsSpeaker(this);

        imagePreview = (ImageView) findViewById(R.id.shareImagePreview);
        textPreview = (TextView) findViewById(R.id.shareTextPreview);
        promptInput = (EditText) findViewById(R.id.sharePrompt);
        sendBtn = (TextView) findViewById(R.id.shareSendBtn);
        statusText = (TextView) findViewById(R.id.shareStatus);
        answerView = (TextView) findViewById(R.id.shareAnswer);

        ImageButton closeBtn = (ImageButton) findViewById(R.id.shareCloseBtn);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        sendBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startShare();
            }
        });

        parseIntent(getIntent());
        configureUi();
    }

    private void parseIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_PROCESS_TEXT.equals(action)) {
            CharSequence cs = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
            if (cs != null) {
                sharedText = cs.toString();
            }
            return;
        }
        String type = intent.getType();
        if (type != null && type.startsWith("image/")) {
            try {
                imageUri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            } catch (Exception ignored) {
            }
            if (imageUri == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0) {
                imageUri = intent.getClipData().getItemAt(0).getUri();
            }
        }
        if (imageUri == null) {
            CharSequence cs = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (cs == null) {
                cs = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT);
            }
            if (cs != null) {
                sharedText = cs.toString();
            }
        }
    }

    private void configureUi() {
        if (imageUri != null) {
            promptInput.setText(R.string.share_prompt_image);
            statusText.setText(R.string.share_image_loading);
            statusText.setTextColor(0xFF9B8CFF);
            statusText.setVisibility(View.VISIBLE);
            loadPreview(imageUri);
        } else if (!TextUtils.isEmpty(sharedText)) {
            promptInput.setText(R.string.share_prompt_text);
            textPreview.setText(TextUtil.truncate(sharedText.trim(), 1500));
            textPreview.setVisibility(View.VISIBLE);
        } else {
            promptInput.setEnabled(false);
            sendBtn.setEnabled(false);
            sendBtn.setAlpha(0.45f);
            answerView.setText(R.string.share_nothing);
            answerView.setTextColor(0xFFFF9AA2);
        }
    }

    private void loadPreview(final Uri uri) {
        io.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap bmp = decodePreview(uri);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed) {
                            return;
                        }
                        if (bmp != null) {
                            imagePreview.setImageBitmap(bmp);
                            imagePreview.setVisibility(View.VISIBLE);
                            if (!sending) {
                                statusText.setVisibility(View.GONE);
                            }
                        } else {
                            statusText.setText(R.string.share_image_error);
                            statusText.setTextColor(0xFFFF9AA2);
                        }
                    }
                });
            }
        });
    }

    private void startShare() {
        if (sending || destroyed) {
            return;
        }
        if (imageUri == null && TextUtils.isEmpty(sharedText)) {
            return;
        }
        final String prompt = promptInput.getText().toString().trim().isEmpty()
                ? "این محتوا را تحلیل کن." : promptInput.getText().toString().trim();
        lastPromptUsed = prompt;
        sending = true;
        sendBtn.setEnabled(false);
        sendBtn.setAlpha(0.5f);
        promptInput.setEnabled(false);
        statusText.setText(R.string.share_sending);
        statusText.setTextColor(0xFF9B8CFF);
        statusText.setVisibility(View.VISIBLE);
        answerView.setText(R.string.share_thinking);
        answerView.setTextColor(0xFF94A3C4);
        tts.stop();
        io.execute(new Runnable() {
            @Override
            public void run() {
                runShare(prompt);
            }
        });
    }

    private void runShare(final String userPrompt) {
        final String apiKey = prefs.getApiKey();
        if (apiKey == null || apiKey.trim().isEmpty()) {
            finishOnMain(null, getString(R.string.share_no_key));
            return;
        }
        try {
            JSONArray messages = new JSONArray();
            String sys = SystemPrompt.buildFor(getApplicationContext(), prefs, store)
                    + "\nکاربر یک محتوا (متن یا عکس) را از برنامه‌ی دیگری برایت فرستاده است. پاسخ را فارسی، دقیق، کاربردی و مناسب شنیدن بده.";
            messages.put(new JSONObject().put("role", "system").put("content", sys));
            JSONObject user = new JSONObject();
            user.put("role", "user");
            if (imageUri != null) {
                String dataUrl = encodeImageForModel(imageUri);
                if (dataUrl == null) {
                    finishOnMain(null, getString(R.string.share_image_error));
                    return;
                }
                JSONArray parts = new JSONArray();
                parts.put(new JSONObject().put("type", "text").put("text", userPrompt));
                parts.put(new JSONObject().put("type", "image_url")
                        .put("image_url", new JSONObject().put("url", dataUrl)));
                user.put("content", parts);
            } else {
                String text = userPrompt + "\n\nمتن ارسالی کاربر:\n" + TextUtil.truncate(sharedText == null ? "" : sharedText, 6000);
                user.put("content", text);
            }
            messages.put(user);
            final StringBuilder acc = new StringBuilder();
            AiClient.ChatResult res = AiClient.streamChat(
                    prefs.getBaseUrl(), apiKey, prefs.getChatModel(), messages, null,
                    prefs.getReasoningEffort(), prefs.getOpenCodeSessionId(), new AiClient.StreamListener() {
                        @Override
                        public void onDelta(final String piece) {
                            acc.append(piece);
                            main.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (!destroyed) {
                                        answerView.setTextColor(0xFFF4F6FF);
                                        answerView.setText(acc.toString());
                                    }
                                }
                            });
                        }
                    });
            String finalText = (res.content != null && !res.content.trim().isEmpty())
                    ? res.content.trim() : acc.toString().trim();
            if (finalText.isEmpty()) {
                finishOnMain(null, getString(R.string.share_model_error) + " پاسخ خالی از مدل دریافت شد.");
                return;
            }
            finishOnMain(finalText, null);
        } catch (final AiClient.ApiException e) {
            finishOnMain(null, getString(R.string.share_model_error) + " " + e.getMessage());
        } catch (Throwable t) {
            String msg = t.getMessage() == null ? t.getClass().getSimpleName() : TextUtil.truncate(t.getMessage(), 150);
            finishOnMain(null, getString(R.string.share_model_error) + " " + msg);
        }
    }

    private void finishOnMain(final String answer, final String error) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed) {
                    return;
                }
                sending = false;
                sendBtn.setEnabled(true);
                sendBtn.setAlpha(1f);
                promptInput.setEnabled(true);
                if (error != null) {
                    statusText.setText(error);
                    statusText.setTextColor(0xFFFF9AA2);
                    statusText.setVisibility(View.VISIBLE);
                    answerView.setTextColor(0xFFF4F6FF);
                    answerView.setText("");
                    return;
                }
                statusText.setText(R.string.share_done);
                statusText.setTextColor(0xFF34D399);
                statusText.setVisibility(View.VISIBLE);
                answerView.setTextColor(0xFFF4F6FF);
                answerView.setText(answer);
                try {
                    String label = (imageUri != null ? "[عکس] " : "[متن] ") + lastPromptUsed;
                    store.insert(Message.user(TextUtil.truncate(label, 300)));
                    store.insert(Message.assistant(-1, answer, System.currentTimeMillis()));
                } catch (Exception ignored) {
                }
                if (prefs.isTtsEnabled()) {
                    tts.speak(answer, prefs.getBaseUrl(), prefs.getApiKey(), prefs.getTtsModel(),
                            prefs.getTtsVoice(), prefs.getTtsLang(), new TtsSpeaker.Callback() {
                                @Override
                                public void onDone() {
                                }

                                @Override
                                public void onNotice(String message) {
                                    if (!destroyed) {
                                        statusText.setText(message);
                                    }
                                }
                            });
                }
            }
        });
    }

    private Bitmap decodePreview(Uri uri) {
        try {
            ContentResolver cr = getContentResolver();
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            InputStream is = cr.openInputStream(uri);
            if (is == null) {
                return null;
            }
            BitmapFactory.decodeStream(is, null, bounds);
            is.close();
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            if (maxDim <= 0) {
                return null;
            }
            int sample = 1;
            while (maxDim / sample > 600) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            is = cr.openInputStream(uri);
            if (is == null) {
                return null;
            }
            Bitmap bmp = BitmapFactory.decodeStream(is, null, opts);
            is.close();
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Downscales/rotates the shared image and returns a JPEG data URL for the vision model. */
    private String encodeImageForModel(Uri uri) {
        InputStream is = null;
        try {
            ContentResolver cr = getContentResolver();
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            is = cr.openInputStream(uri);
            if (is == null) {
                return null;
            }
            BitmapFactory.decodeStream(is, null, bounds);
            is.close();
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            if (maxDim <= 0) {
                return null;
            }
            int sample = 1;
            while (maxDim / sample > 1280) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            is = cr.openInputStream(uri);
            if (is == null) {
                return null;
            }
            Bitmap bmp = BitmapFactory.decodeStream(is, null, opts);
            is.close();
            if (bmp == null) {
                return null;
            }
            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try {
                is = cr.openInputStream(uri);
                if (is != null) {
                    ExifInterface exif = new ExifInterface(is);
                    orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                    is.close();
                }
            } catch (Exception ignored) {
            }
            int rotation = 0;
            if (orientation == ExifInterface.ORIENTATION_ROTATE_90 || orientation == ExifInterface.ORIENTATION_TRANSPOSE) {
                rotation = 90;
            } else if (orientation == ExifInterface.ORIENTATION_ROTATE_180) {
                rotation = 180;
            } else if (orientation == ExifInterface.ORIENTATION_ROTATE_270 || orientation == ExifInterface.ORIENTATION_TRANSVERSE) {
                rotation = 270;
            }
            if (rotation != 0) {
                Matrix m = new Matrix();
                m.postRotate(rotation);
                Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
                if (rotated != bmp) {
                    bmp.recycle();
                }
                bmp = rotated;
            }
            int max2 = Math.max(bmp.getWidth(), bmp.getHeight());
            if (max2 > 1280) {
                float scale = 1280f / max2;
                Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(bmp.getWidth() * scale)),
                        Math.max(1, Math.round(bmp.getHeight() * scale)), true);
                if (scaled != bmp) {
                    bmp.recycle();
                }
                bmp = scaled;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 72, bos);
            bmp.recycle();
            byte[] bytes = bos.toByteArray();
            if (bytes.length == 0 || bytes.length > 3000000) {
                return null;
            }
            return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP);
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                if (is != null) {
                    is.close();
                }
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        AppLockHelper.ensureUnlocked(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (tts != null) {
            tts.stop();
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (tts != null) {
            tts.shutdown();
        }
        io.shutdownNow();
        if (store != null) {
            store.close();
        }
        super.onDestroy();
    }
}
