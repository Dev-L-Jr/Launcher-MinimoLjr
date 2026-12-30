package br.com.minimojr;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONTokener;

import java.util.Locale;

/**
 * Leitura em voz alta do guia, um trecho por vez. O WebView do Android não tem voz
 * própria, por isso a fala usa o TextToSpeech e o HTML só destaca e entrega o texto.
 */
final class GuideReader {
    // Cria, dentro da página, a lista de trechos e o destaque do que está sendo lido.
    private static final String SCRIPT =
        "(function(){"
        + "if(window.guideRead)return window.guideBlocks.length;"
        + "window.guideBlocks=Array.from(document.querySelectorAll("
        + "'header, .lesson-card h2, .lesson-card .intro-text, .big-steps li, .tip-box'));"
        + "var css=document.createElement('style');"
        + "css.textContent='.lendo{outline:6px solid #ff9800;outline-offset:2px;border-radius:12px}';"
        + "document.head.appendChild(css);"
        // Se a pessoa rolou para outro ponto, continua do que está na tela.
        + "window.guideStart=function(i){var r=guideBlocks[i].getBoundingClientRect();"
        + "if(r.bottom>innerHeight*0.2&&r.top<innerHeight*0.9)return i;"
        + "for(var k=0;k<guideBlocks.length;k++){"
        + "if(guideBlocks[k].getBoundingClientRect().bottom>innerHeight*0.35)return k;}return i;};"
        + "window.guideRead=function(i){"
        + "guideBlocks.forEach(function(e){e.classList.remove('lendo')});"
        + "var el=guideBlocks[i];el.classList.add('lendo');el.scrollIntoView({block:'center'});"
        + "var t=el.innerText;if(el.tagName==='LI')t='Passo '+t.trim().replace(/^(\\d+)\\s*/,'$1. ');"
        + "return t.replace(/[\\u2022\\u2191]/g,' ').replace(/\\s+/g,' ').trim();};"
        + "return window.guideBlocks.length;})()";

    private final Activity activity;
    private final WebView web;
    private final LinearLayout controls;
    private final TextView playButton, autoButton;
    private TextToSpeech voice;
    private boolean voiceReady = false, released = false;
    private boolean playing = false, auto = false, started = false;
    private int count = 0, index = 0, token = 0;

    GuideReader(Activity activity, WebView web, Runnable exit) {
        this.activity = activity;
        this.web = web;

        controls = new LinearLayout(activity);
        controls.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(activity), bottom = new LinearLayout(activity);
        top.addView(button("⏮ Voltar", () -> step(-1)), cell(1));
        playButton = button("▶ Ouvir", this::togglePlay);
        top.addView(playButton, cell(1));
        top.addView(button("Avançar ⏭", () -> step(1)), cell(1));
        autoButton = button("Avançar sozinho: não", this::toggleAuto);
        bottom.addView(autoButton, cell(2));
        bottom.addView(button("Sair", exit), cell(1));
        controls.addView(top);
        controls.addView(bottom);

        voice = new TextToSpeech(activity, status -> {
            if (released || status != TextToSpeech.SUCCESS) return;
            int language = voice.setLanguage(new Locale("pt", "BR"));
            voiceReady = language != TextToSpeech.LANG_MISSING_DATA
                    && language != TextToSpeech.LANG_NOT_SUPPORTED;
            voice.setSpeechRate(0.9f); // um pouco mais devagar que o normal
            voice.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) {}
                @Override public void onDone(String id) { activity.runOnUiThread(() -> finished(id, true)); }
                @Override public void onError(String id) { activity.runOnUiThread(() -> finished(id, false)); }
            });
        });
    }

    View controls() { return controls; }

    void pageReady() {
        web.evaluateJavascript(SCRIPT, result -> {
            try { count = Integer.parseInt(result); }
            catch (NumberFormatException ignored) {}
        });
    }

    private boolean ready() {
        if (voiceReady && count > 0) return true;
        Toast.makeText(activity, "Voz em português ainda não disponível", Toast.LENGTH_SHORT).show();
        return false;
    }

    private void togglePlay() {
        if (playing) { pause(); return; }
        if (!ready()) return;
        setPlaying(true);
        int request = ++token;
        if (!started) { read(index, request); return; }
        web.evaluateJavascript("guideStart(" + index + ")", result -> {
            if (request != token) return;
            try { index = Integer.parseInt(result); }
            catch (NumberFormatException ignored) {}
            read(index, request);
        });
    }

    private void step(int direction) {
        if (!ready()) return;
        int next = started ? index + direction : 0;
        if (next < 0 || next >= count) {
            Toast.makeText(activity, direction > 0 ? "Fim do guia" : "Início do guia", Toast.LENGTH_SHORT).show();
            return;
        }
        index = next;
        setPlaying(true);
        read(index, ++token);
    }

    // O número do pedido descarta respostas de trechos que já foram interrompidos.
    private void read(int block, int request) {
        started = true;
        voice.stop();
        web.evaluateJavascript("guideRead(" + block + ")", result -> {
            if (released || request != token) return;
            try {
                String text = String.valueOf(new JSONTokener(result).nextValue());
                if (voice.speak(text, TextToSpeech.QUEUE_FLUSH, null, String.valueOf(request))
                        != TextToSpeech.SUCCESS) setPlaying(false);
            } catch (org.json.JSONException e) { setPlaying(false); }
        });
    }

    private void finished(String id, boolean success) {
        if (released || !id.equals(String.valueOf(token))) return;
        if (success && auto && index + 1 < count) read(++index, ++token);
        else setPlaying(false);
    }

    private void toggleAuto() {
        auto = !auto;
        autoButton.setText(auto ? "Avançar sozinho: sim" : "Avançar sozinho: não");
    }

    private void setPlaying(boolean value) {
        playing = value;
        playButton.setText(value ? "⏸ Pausar" : "▶ Ouvir");
        web.setKeepScreenOn(value); // a tela não apaga no meio da leitura
    }

    // Para a fala; "Ouvir" recomeça o trecho atual.
    void pause() {
        token++;
        if (voice != null) voice.stop();
        setPlaying(false);
    }

    void release() {
        if (released) return;
        pause();
        released = true;
        voice.shutdown();
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private TextView button(String label, Runnable action) {
        TextView view = new TextView(activity);
        view.setText(label);
        view.setTextSize(17);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setTextColor(Color.BLACK);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(56));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Color.WHITE);
        shape.setCornerRadius(dp(28));
        view.setBackground(shape);
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private LinearLayout.LayoutParams cell(int weight) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, weight);
        params.setMargins(dp(3), dp(6), dp(3), 0);
        return params;
    }
}
