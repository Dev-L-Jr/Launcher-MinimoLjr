package br.com.minimojr;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/** Índice vertical "#, A-Z": toque ou arraste para saltar até a inicial. */
final class AlphabetIndexView extends View {
    interface Listener {
        void onLetter(char letter);
        void onRelease();
    }

    static final String LETTERS = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Listener listener;
    private String available = "";
    private int active = -1;

    AlphabetIndexView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        setContentDescription("Índice alfabético");
    }

    /** Letras que têm aplicativo ficam brancas; as demais, apagadas. */
    void setAvailable(String letters) {
        available = letters;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float cell = (float) getHeight() / LETTERS.length();
        float maxText = 13 * getResources().getDisplayMetrics().scaledDensity;
        paint.setTextSize(Math.min(maxText, cell * 0.85f));
        float center = -(paint.ascent() + paint.descent()) / 2;
        for (int i = 0; i < LETTERS.length(); i++) {
            boolean has = available.indexOf(LETTERS.charAt(i)) >= 0;
            paint.setColor(i == active ? 0xFFFFFFFF : has ? 0xFFDDDDDD : 0xFF555555);
            canvas.drawText(LETTERS, i, i + 1, getWidth() / 2f, cell * i + cell / 2 + center, paint);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            getParent().requestDisallowInterceptTouchEvent(true);
            int i = (int) (e.getY() / Math.max(1, getHeight()) * LETTERS.length());
            i = Math.max(0, Math.min(LETTERS.length() - 1, i));
            if (i != active) {
                active = i;
                listener.onLetter(LETTERS.charAt(i));
                invalidate();
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            active = -1;
            listener.onRelease();
            invalidate();
        }
        return true;
    }
}
