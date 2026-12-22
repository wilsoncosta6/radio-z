package com.radioz.app;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Tela da Rádio Z 98.6 FM, programa Frequência Verde com a Lune.
 * Visual inspirado no protótipo web aprovado: verde profundo com brilho
 * radial, guitarra da capa, mostrador de sintonia e só o essencial.
 * Sem histórico de falas, sem teste e sem debug.
 */
public class MainActivity extends Activity {

    private static final int BG = Color.rgb(5, 8, 7);
    private static final int SURFACE = Color.rgb(13, 21, 17);
    private static final int SURFACE2 = Color.rgb(18, 36, 26);
    private static final int GREEN = Color.rgb(34, 229, 132);
    private static final int AMBER = Color.rgb(255, 182, 72);
    private static final int TEXT = Color.rgb(240, 248, 243);
    private static final int MUTED = Color.rgb(159, 184, 168);
    private static final int BORDER = Color.rgb(35, 74, 50);

    private TextView statusView;
    private TextView nowView;
    private TextView onAirView;
    private Button toggleButton;
    private Button permissionButton;
    private TextView permissionHint;
    private final Button[] freqButtons = new Button[4];
    private final int[] freqValues = {1, 2, 3, 5};
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            refreshUi();
            handler.postDelayed(this, 700);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout frame = new FrameLayout(this);
        frame.addView(new GlowView(this), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(22), dp(20), dp(28));
        scroll.addView(root);
        frame.addView(scroll);

        // Topo: programa e relógio de estúdio.
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView program = text("FREQUÊNCIA VERDE", 13, GREEN, true);
        program.setLetterSpacing(0.28f);
        top.addView(program, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        onAirView = text("● NO AR", 13, AMBER, true);
        onAirView.setLetterSpacing(0.18f);
        top.addView(onAirView);
        root.addView(top);
        spacer(root, 14);

        // Capa com a guitarra, cantos arredondados via moldura do painel.
        LinearLayout coverCard = card();
        coverCard.setPadding(dp(6), dp(6), dp(6), dp(6));
        ImageView cover = new ImageView(this);
        cover.setImageResource(R.drawable.banner);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setAdjustViewBounds(true);
        coverCard.addView(cover, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(210)));
        root.addView(coverCard);
        spacer(root, 18);

        TextView title = centeredText("RÁDIO Z", 52, TEXT, true);
        title.setLetterSpacing(0.04f);
        root.addView(title);
        TextView freq = centeredText("98.6 FM", 34, GREEN, true);
        freq.setLetterSpacing(0.10f);
        root.addView(freq);
        spacer(root, 8);
        TextView pill = centeredText("  Frequência Verde, com a Lune  ", 14, GREEN, true);
        pill.setBackground(pillBackground(SURFACE2, BORDER));
        pill.setPadding(dp(14), dp(7), dp(14), dp(7));
        LinearLayout pillRow = new LinearLayout(this);
        pillRow.setGravity(Gravity.CENTER);
        pillRow.addView(pill);
        root.addView(pillRow);
        spacer(root, 18);

        // Mostrador de sintonia.
        LinearLayout dialCard = card();
        DialView dial = new DialView(this);
        dialCard.addView(dial, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(118)));
        root.addView(dialCard);
        spacer(root, 14);

        // Estado e música atual.
        LinearLayout statusCard = card();
        statusCard.setGravity(Gravity.CENTER_HORIZONTAL);
        statusView = centeredText("Rádio desligada.", 16, TEXT, true);
        statusCard.addView(statusView);
        nowView = centeredText("", 15, AMBER, false);
        statusCard.addView(nowView);
        root.addView(statusCard);
        spacer(root, 16);

        toggleButton = bigButton("▶  Ligar a rádio");
        toggleButton.setOnClickListener(v -> toggleRadio());
        root.addView(toggleButton);
        spacer(root, 24);

        TextView q = text("A LUNE ENTRA A CADA QUANTAS MÚSICAS?", 12, MUTED, true);
        q.setLetterSpacing(0.22f);
        q.setGravity(Gravity.CENTER);
        root.addView(q);
        LinearLayout freqRow = new LinearLayout(this);
        freqRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < freqValues.length; i++) {
            final int value = freqValues[i];
            Button b = new Button(this);
            b.setText(String.valueOf(value));
            b.setTextSize(18);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setOnClickListener(v -> {
                getSharedPreferences(RadioService.PREFS, MODE_PRIVATE)
                        .edit().putInt(RadioService.PREF_FREQ, value).apply();
                refreshUi();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, dp(52), 1f);
            lp.setMargins(dp(4), dp(10), dp(4), dp(4));
            b.setLayoutParams(lp);
            freqButtons[i] = b;
            freqRow.addView(b);
        }
        root.addView(freqRow);
        spacer(root, 16);

        permissionButton = bigButton("Permitir enxergar o Spotify");
        permissionButton.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            } catch (Exception ignored) { }
        });
        root.addView(permissionButton);
        permissionHint = centeredText(
                "É o acesso a notificações que deixa a Rádio Z saber qual música "
                + "está tocando. Nenhuma notificação sua é lida ou guardada.",
                13, MUTED, false);
        root.addView(permissionHint);
        spacer(root, 10);
        root.addView(centeredText(
                "Toque sua playlist da Rádio Z no Spotify, ligue a rádio aqui "
                + "e bloqueie a tela. A Lune entra entre os blocos.",
                13, MUTED, false));

        setContentView(frame);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        handler.post(refresh);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private void toggleRadio() {
        Intent intent = new Intent(this, RadioService.class);
        if (RadioService.running) {
            intent.setAction(RadioService.ACTION_STOP);
            startService(intent);
        } else {
            intent.setAction(RadioService.ACTION_START);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
        }
        handler.postDelayed(this::refreshUi, 400);
    }

    private boolean hasListenerAccess() {
        String flat = Settings.Secure.getString(
                getContentResolver(), "enabled_notification_listeners");
        if (TextUtils.isEmpty(flat)) return false;
        ComponentName me = new ComponentName(this, MediaListener.class);
        for (String part : flat.split(":")) {
            ComponentName cn = ComponentName.unflattenFromString(part);
            if (me.equals(cn)) return true;
        }
        return false;
    }

    private void refreshUi() {
        statusView.setText(RadioService.status);
        String now = RadioService.nowPlaying;
        nowView.setText(now == null || now.isEmpty() ? "" : now);
        nowView.setVisibility(now == null || now.isEmpty() ? View.GONE : View.VISIBLE);
        toggleButton.setText(RadioService.running ? "■  Desligar a rádio" : "▶  Ligar a rádio");
        onAirView.setTextColor(RadioService.running ? AMBER : MUTED);
        boolean granted = hasListenerAccess();
        permissionButton.setVisibility(granted ? View.GONE : View.VISIBLE);
        permissionHint.setVisibility(granted ? View.GONE : View.VISIBLE);
        SharedPreferences p = getSharedPreferences(RadioService.PREFS, MODE_PRIVATE);
        int freq = p.getInt(RadioService.PREF_FREQ, 2);
        for (int i = 0; i < freqButtons.length; i++) {
            boolean selected = freqValues[i] == freq;
            freqButtons[i].setBackground(pillBackground(
                    selected ? GREEN : SURFACE, selected ? GREEN : BORDER));
            freqButtons[i].setTextColor(selected ? Color.rgb(3, 36, 15) : MUTED);
        }
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(16, 32, 23), SURFACE});
        d.setCornerRadius(dp(22));
        d.setStroke(dp(1), BORDER);
        c.setBackground(d);
        c.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return c;
    }

    private GradientDrawable pillBackground(int color, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(999));
        d.setStroke(dp(1), stroke);
        return d;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private TextView centeredText(String s, int sp, int color, boolean bold) {
        TextView tv = text(s, sp, color, bold);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dp(2), 0, dp(2));
        return tv;
    }

    private Button bigButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(18);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(Color.rgb(3, 36, 15));
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{GREEN, Color.rgb(120, 245, 170)});
        d.setCornerRadius(dp(999));
        b.setBackground(d);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(15), dp(16), dp(15));
        b.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private void spacer(LinearLayout root, int dpValue) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(dpValue)));
        root.addView(v);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    /** Fundo com brilho radial verde no topo, como o protótipo web. */
    private class GlowView extends View {
        private final Paint paint = new Paint();
        GlowView(Context context) { super(context); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            paint.setShader(new RadialGradient(w / 2f, -h * 0.15f, w * 1.1f,
                    new int[]{Color.rgb(20, 54, 38), Color.rgb(13, 21, 17), BG},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
        }
    }

    /** Mostrador FM 88 a 108 com agulha âmbar sintonizada em 98.6. */
    private class DialView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        DialView(Context context) { super(context); }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            float left = dp(16), right = w - dp(16);
            float scaleY = h * 0.58f;
            float min = 88f, max = 108f, station = 98.6f;

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(3));
            paint.setColor(BORDER);
            canvas.drawLine(left, scaleY, right, scaleY, paint);

            paint.setTextAlign(Paint.Align.CENTER);
            for (int f = 88; f <= 108; f++) {
                float x = left + (right - left) * (f - min) / (max - min);
                boolean major = f % 4 == 0;
                paint.setColor(major ? MUTED : BORDER);
                paint.setStrokeWidth(dp(major ? 2 : 1));
                canvas.drawLine(x, scaleY, x, scaleY - dp(major ? 18 : 10), paint);
                if (major) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setTextSize(dp(12));
                    paint.setTypeface(Typeface.DEFAULT_BOLD);
                    canvas.drawText(String.valueOf(f), x, scaleY + dp(24), paint);
                    paint.setStyle(Paint.Style.STROKE);
                }
            }

            float needleX = left + (right - left) * (station - min) / (max - min);
            paint.setColor(Color.argb(80, 255, 182, 72));
            paint.setStrokeWidth(dp(11));
            canvas.drawLine(needleX, scaleY - dp(36), needleX, scaleY + dp(10), paint);
            paint.setColor(AMBER);
            paint.setStrokeWidth(dp(3));
            canvas.drawLine(needleX, scaleY - dp(40), needleX, scaleY + dp(12), paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(needleX, scaleY - dp(44), dp(6), paint);

            paint.setColor(GREEN);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(dp(15));
            canvas.drawText("98,6", needleX, scaleY + dp(44), paint);
        }
    }
}
