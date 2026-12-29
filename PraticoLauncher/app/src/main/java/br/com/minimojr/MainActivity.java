package br.com.minimojr;

import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.ImageDecoder;
import android.util.Size;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import java.io.IOException;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String PREFS = "launcher_settings";
    private static final String KEY_APPS = "home_apps";
    private static final String KEY_CLOCK = "clock_visible";
    private static final String KEY_CHARACTER_WALLPAPER = "character_wallpaper_uri";
    private static final int REQUEST_CHARACTER_WALLPAPER = 741;
    private static final long LIBRARY_IN_MS = 235L;
    private static final long LIBRARY_OUT_MS = 165L;
    private static final int NAVY = Color.rgb(16, 16, 16);
    private static final int BLACK = Color.rgb(5, 5, 5);
    private static final int WHITE = Color.WHITE;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService appLoader = Executors.newSingleThreadExecutor();
    private final ExecutorService wallpaperLoader = Executors.newSingleThreadExecutor();
    private Runnable screenMotion;
    private volatile List<ApplicationInfo> cachedApps = null;
    private volatile boolean appLoadRunning = false;
    private SharedPreferences prefs;
    private LinearLayout root;
    private boolean editing = false;
    private boolean libraryVisible = false;
    private String draggedPackage;
    private float globalDownY;
    private boolean globalSwipeHandled = false;
    private TextView clockView;
    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            if (clockView != null) {
                SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", new Locale("pt", "BR"));
                fmt.setTimeZone(TimeZone.getTimeZone("America/Sao_Paulo"));
                clockView.setText(fmt.format(new Date()));
                handler.postDelayed(this, 1000);
            }
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(NAVY);
        getWindow().setNavigationBarColor(NAVY);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        preloadApps();
        showHome();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(clockTick);
        appLoader.shutdownNow();
        wallpaperLoader.shutdownNow();
        super.onDestroy();
    }

    private int dp(float v) { return (int)(v * getResources().getDisplayMetrics().density + 0.5f); }
    private GradientDrawable bg(int color, int strokeColor, int strokeDp, int radiusDp) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(dp(strokeDp), strokeColor); return d;
    }
    private TextView text(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(size); t.setTextColor(color);
        t.setGravity(Gravity.CENTER); if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD); return t;
    }
    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l;
    }
    private void base(int color) {
        root = column(); root.setBackgroundColor(color); root.setPadding(dp(14), dp(12), dp(14), dp(12));
        setContentView(root);
    }
    private List<ApplicationInfo> installedApps() {
        List<ApplicationInfo> all = getPackageManager().getInstalledApplications(PackageManager.GET_META_DATA);
        List<ApplicationInfo> out = new ArrayList<>();
        for (ApplicationInfo ai : all) {
            Intent launch = getPackageManager().getLaunchIntentForPackage(ai.packageName);
            if (launch != null && !ai.packageName.equals(getPackageName())) out.add(ai);
        }
        Collections.sort(out, (a,b) -> label(a).compareToIgnoreCase(label(b)));
        return out;
    }
    private String label(ApplicationInfo ai) { return getPackageManager().getApplicationLabel(ai).toString(); }
    private List<String> homePackages() {
        String raw = prefs.getString(KEY_APPS, ""); List<String> list = new ArrayList<>();
        if (!raw.isEmpty()) for (String s : raw.split("\\n")) if (!s.trim().isEmpty()) list.add(s.trim());
        if (list.isEmpty()) {
            List<ApplicationInfo> apps = installedApps();
            for (int i=0; i<Math.min(6, apps.size()); i++) list.add(apps.get(i).packageName);
            savePackages(list);
        }
        return list;
    }
    private void savePackages(List<String> list) { prefs.edit().putString(KEY_APPS, String.join("\n", list)).apply(); }

    private void showHome() {
        editing = false; libraryVisible = false; handler.removeCallbacks(clockTick); base(BLACK);
        loadCharacterWallpaper();
        if (prefs.getBoolean(KEY_CLOCK, true)) {
            LinearLayout panel = column(); panel.setGravity(Gravity.CENTER); panel.setBackground(bg(0xB8000000, 0, 0, 12));
            clockView = text("--:--", 54, WHITE, true); panel.addView(clockView, new LinearLayout.LayoutParams(-1, dp(132)));
            panel.setOnLongClickListener(v -> { prefs.edit().putBoolean(KEY_CLOCK, false).apply(); showHome(); return true; });
            panel.setOnTouchListener(longPressListener(2000, () -> { prefs.edit().putBoolean(KEY_CLOCK, false).apply(); showHome(); }));
            root.addView(panel, new LinearLayout.LayoutParams(-1, dp(145)));
            handler.post(clockTick);
        } else clockView = null;
        TextView hint = text("", 12, 0xFF9E9E9E, false); root.addView(hint);
        GridLayout grid = new GridLayout(this); grid.setColumnCount(2); grid.setUseDefaultMargins(false);
        List<String> packages = homePackages();
        for (String pkg : packages) {
            ApplicationInfo ai = findApp(pkg); if (ai != null) grid.addView(appTile(ai, false, grid), tileParams());
        }
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(false); scroll.addView(grid);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.setOnTouchListener(homeGestureListener());
    }

    private GridLayout.LayoutParams tileParams() {
        GridLayout.LayoutParams p = new GridLayout.LayoutParams(); p.width = 0; p.height = dp(174);
        p.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f); p.setMargins(dp(4), dp(5), dp(4), dp(5)); return p;
    }
    private View appTile(ApplicationInfo ai, boolean editMode, GridLayout parent) {
        LinearLayout tile = column(); tile.setGravity(Gravity.CENTER); tile.setPadding(dp(4), dp(6), dp(4), dp(6));
        tile.setBackground(bg(editMode ? 0xFF202020 : 0x00000000, editMode ? 0xFFFFFFFF : 0x00000000, editMode ? 2 : 0, 14));
        try {
            android.graphics.drawable.Drawable icon = getPackageManager().getApplicationIcon(ai);
            android.widget.ImageView image = new android.widget.ImageView(this); image.setImageDrawable(icon);
            image.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            tile.addView(image, new LinearLayout.LayoutParams(dp(120), dp(120)));
        } catch (Exception ignored) {}
        TextView name = text(label(ai), 17, WHITE, true); name.setMaxLines(2); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, dp(46)); np.topMargin = dp(3); tile.addView(name, np);
        if (editMode) {
            tile.setTag(ai.packageName);
            tile.setOnLongClickListener(v -> {
                draggedPackage = ai.packageName;
                ClipData data = ClipData.newPlainText("package", ai.packageName);
                v.startDragAndDrop(data, new View.DragShadowBuilder(v), v, 0); return true;
            });
            tile.setOnDragListener((v,event) -> {
                if (event.getAction() == DragEvent.ACTION_DRAG_STARTED) return true;
                if (event.getAction() == DragEvent.ACTION_DRAG_ENTERED) { v.setAlpha(0.55f); return true; }
                if (event.getAction() == DragEvent.ACTION_DRAG_EXITED) { v.setAlpha(1f); return true; }
                if (event.getAction() == DragEvent.ACTION_DROP) {
                    v.setAlpha(1f); String target = (String)v.getTag(); reorder(draggedPackage, target); return true;
                }
                if (event.getAction() == DragEvent.ACTION_DRAG_ENDED) v.setAlpha(1f);
                return true;
            });
        } else {
            tile.setOnClickListener(v -> launch(ai.packageName));
            tile.setOnLongClickListener(v -> { showAppActions(ai); return true; });
        }
        return tile;
    }

    private void reorder(String from, String to) {
        if (from == null || from.equals(to)) return;
        List<String> list = homePackages(); int a = list.indexOf(from), b = list.indexOf(to);
        if (a >= 0 && b >= 0) { list.remove(a); b = list.indexOf(to); list.add(Math.max(0,b), from); savePackages(list); showEditHome(); }
    }
    private ApplicationInfo findApp(String pkg) {
        try { return getPackageManager().getApplicationInfo(pkg, 0); } catch (Exception e) { return null; }
    }
    private void launch(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) startActivity(i); else Toast.makeText(this, "Aplicativo indisponível", Toast.LENGTH_SHORT).show();
    }
    private void showAppActions(ApplicationInfo ai) {
        new AlertDialog.Builder(this).setTitle(label(ai)).setItems(new String[]{"Abrir", "Remover da tela inicial", "Desinstalar"}, (d,which) -> {
            if (which == 0) launch(ai.packageName);
            else if (which == 1) { List<String> l=homePackages(); l.remove(ai.packageName); savePackages(l); showHome(); }
            else uninstall(ai.packageName);
        }).show();
    }
    private void uninstall(String pkg) {
        try { Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg)); startActivity(i); }
        catch (Exception e) { Toast.makeText(this, "Não foi possível abrir o desinstalador", Toast.LENGTH_SHORT).show(); }
    }

    private View.OnTouchListener longPressListener(long duration, Runnable action) {
        return new View.OnTouchListener() {
            final Handler h = new Handler(Looper.getMainLooper()); boolean fired = false;
            final Runnable r = () -> { fired = true; action.run(); };
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) { fired=false; h.postDelayed(r,duration); return true; }
                if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) { h.removeCallbacks(r); return fired; }
                return true;
            }
        };
    }
    private View.OnTouchListener homeGestureListener() {
        final float[] y = new float[1]; final Handler h = new Handler(Looper.getMainLooper()); final boolean[] fired={false};
        final Runnable longPress = () -> { fired[0]=true; showSettings(); };
        return (v,e) -> {
            if (e.getAction()==MotionEvent.ACTION_DOWN) { y[0]=e.getY(); fired[0]=false; h.postDelayed(longPress,2000); return true; }
            if (e.getAction()==MotionEvent.ACTION_MOVE) { if (Math.abs(e.getY()-y[0])>dp(24)) h.removeCallbacks(longPress); return true; }
            if (e.getAction()==MotionEvent.ACTION_UP) { h.removeCallbacks(longPress); float dy=y[0]-e.getY(); if (dy>dp(65)) showLibrary(); return true; }
            if (e.getAction()==MotionEvent.ACTION_CANCEL) h.removeCallbacks(longPress); return true;
        };
    }

    private void showSettings() {
        handler.removeCallbacks(clockTick); base(NAVY);
        root.addView(text("Configurações", 30, WHITE, true), new LinearLayout.LayoutParams(-1, dp(76)));
        addSetting("Editar tela inicial", "Arraste os aplicativos para reorganizar", this::showEditHome);
        addSetting("Configurar aplicativos principais", "Escolha quais aplicativos aparecem", this::showAppPicker);
        addSetting("Restaurar painel superior", "Reativar o relógio digital", () -> { prefs.edit().putBoolean(KEY_CLOCK,true).apply(); Toast.makeText(this,"Painel restaurado",Toast.LENGTH_SHORT).show(); });
        addSetting("Biblioteca de aplicativos", "Ver todos os aplicativos instalados", this::showLibrary);
        addSetting("Papel de parede de personagem", prefs.getString(KEY_CHARACTER_WALLPAPER, null) == null ? "Escolher imagem da galeria" : "Trocar imagem selecionada", this::chooseCharacterWallpaper);
        addSetting("Sobre", "MinimoJr 1.0.0", () -> new AlertDialog.Builder(this).setMessage("MinimoJr\nVersão 1.0.0\nJava nativo • Android 10+").setPositiveButton("OK",null).show());
        addSetting("Voltar à tela inicial", "", this::showHome);
    }
    private void addSetting(String title, String subtitle, Runnable action) {
        LinearLayout item=column(); item.setGravity(Gravity.CENTER_VERTICAL); item.setPadding(dp(16),dp(12),dp(16),dp(12)); item.setBackground(bg(0xFF1B1B1B,0,0,12));
        TextView t=text(title,20,WHITE,true); t.setGravity(Gravity.START|Gravity.CENTER_VERTICAL); item.addView(t);
        if (!subtitle.isEmpty()) { TextView s=text(subtitle,14,0xFFBDBDBD,false); s.setGravity(Gravity.START|Gravity.CENTER_VERTICAL); item.addView(s); }
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2); p.bottomMargin=dp(10); root.addView(item,p); item.setOnClickListener(v->action.run());
    }
    private void showAppPicker() {
        base(NAVY); root.addView(text("Aplicativos principais",27,WHITE,true));
        ScrollView scroll=new ScrollView(this); LinearLayout list=column(); scroll.addView(list);
        List<ApplicationInfo> apps=installedApps(); List<String> selected=homePackages();
        for (ApplicationInfo ai:apps) {
            CheckBox cb=new CheckBox(this); cb.setText(label(ai)); cb.setTextSize(18); cb.setTextColor(WHITE); cb.setButtonTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF)); cb.setPadding(dp(8),dp(9),dp(8),dp(9)); cb.setChecked(selected.contains(ai.packageName));
            cb.setOnCheckedChangeListener((button,checked)->{ List<String> l=homePackages(); if(checked&&!l.contains(ai.packageName))l.add(ai.packageName); if(!checked)l.remove(ai.packageName); savePackages(l); }); list.addView(cb);
        }
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1)); addSetting("Concluir", "Salvar e voltar", this::showSettings);
    }
    private void showEditHome() {
        editing=true; handler.removeCallbacks(clockTick); base(BLACK);
        TextView title=text("EDITAR TELA INICIAL",22,WHITE,true); title.setBackground(bg(0xFF1B1B1B,0xFFFFFFFF,2,10)); root.addView(title,new LinearLayout.LayoutParams(-1,dp(54)));
        TextView info=text("Segure um aplicativo e arraste até outro espaço.",14,0xFFBDBDBD,false); root.addView(info);
        GridLayout grid=new GridLayout(this); grid.setColumnCount(2);
        for(String pkg:homePackages()){ApplicationInfo ai=findApp(pkg);if(ai!=null)grid.addView(appTile(ai,true,grid),tileParams());}
        ScrollView scroll=new ScrollView(this); scroll.addView(grid); root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        addSetting("Concluir edição", "", this::showSettings);
    }
    // A consulta ao PackageManager acontece fora da thread de interface.
    private void preloadApps() {
        if (appLoadRunning || cachedApps != null) return;
        appLoadRunning = true;
        appLoader.execute(() -> {
            List<ApplicationInfo> result;
            try { result = installedApps(); }
            catch (Exception e) { result = new ArrayList<>(); }
            cachedApps = result;
            appLoadRunning = false;
        });
    }

    private void showLibrary() {
        handler.removeCallbacks(clockTick);
        libraryVisible = true;
        base(0xBF000000);

        // A tela aparece imediatamente. A animação usa somente propriedades
        // de composição (translação e opacidade), sem blur ou bitmap extra.
        root.setAlpha(1f);
        root.setTranslationY(getResources().getDisplayMetrics().heightPixels);
        animateLibrary(root, 0f, LIBRARY_IN_MS, true, null);

        TextView title = text("Aplicativos",28,WHITE,true);
        root.addView(title,new LinearLayout.LayoutParams(-1,dp(62)));
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(2);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(grid);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));

        TextView loading = text("Carregando aplicativos...",14,0xFFBDBDBD,false);
        root.addView(loading,new LinearLayout.LayoutParams(-1,dp(36)));

        TextView back = text("Voltar",18,WHITE,true);
        back.setPadding(0,dp(12),0,dp(12));
        root.addView(back);
        back.setOnClickListener(v -> closeLibrary());

        List<ApplicationInfo> ready = cachedApps;
        if (ready != null) {
            loading.setVisibility(View.GONE);
            addLibraryAppsInBatches(ready, grid, 0);
        } else {
            preloadApps();
            // Reconsulta em pequenos intervalos, sem bloquear o gesto nem a UI.
            waitForApps(grid, loading);
        }

        root.setOnTouchListener((v,e)->{
            if(e.getAction()==MotionEvent.ACTION_DOWN) return true;
            if(e.getAction()==MotionEvent.ACTION_UP) {
                if(e.getY()<dp(30)) closeLibrary();
                return true;
            }
            return true;
        });
    }

    private void animateLibrary(View panel, float target, long duration, boolean opening, Runnable end) {
        if (screenMotion != null) panel.removeCallbacks(screenMotion);
        final float from = panel.getTranslationY();
        screenMotion = new Runnable() {
            long started = -1L;
            @Override public void run() {
                if (panel != root || screenMotion != this) return;
                long now = android.os.SystemClock.uptimeMillis();
                if (started < 0L) started = now;
                float t = Math.min(1f, (now - started) / (float) duration);
                float eased = opening ? 1f - (1f - t) * (1f - t) : t * t * (3f - 2f * t);
                panel.setTranslationY(from + (target - from) * eased);
                if (t < 1f) panel.postOnAnimation(this);
                else { screenMotion = null; panel.setTranslationY(target); if (end != null) end.run(); }
            }
        };
        panel.postOnAnimation(screenMotion);
    }

    private void closeLibrary() {
        if (!libraryVisible || root == null) { showHome(); return; }
        final View oldRoot = root;
        animateLibrary(oldRoot, getResources().getDisplayMetrics().heightPixels, LIBRARY_OUT_MS, false,
                () -> { if (oldRoot == root) showHome(); });
    }

    private void chooseCharacterWallpaper() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, REQUEST_CHARACTER_WALLPAPER);
        } catch (RuntimeException e) {
            Toast.makeText(this, "Não foi possível abrir a galeria", Toast.LENGTH_SHORT).show();
        }
    }

    private void loadCharacterWallpaper() {
        String saved = prefs.getString(KEY_CHARACTER_WALLPAPER, null);
        if (saved == null || saved.isEmpty()) return;
        final Uri uri = Uri.parse(saved);
        wallpaperLoader.execute(() -> {
            Bitmap bitmap = null;
            try {
                ImageDecoder.Source source = ImageDecoder.createSource(getContentResolver(), uri);
                bitmap = ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
                    Size size = info.getSize();
                    int max = 1280;
                    float scale = Math.min(1f, max / (float) Math.max(size.getWidth(), size.getHeight()));
                    decoder.setTargetSize(Math.max(1, Math.round(size.getWidth() * scale)),
                            Math.max(1, Math.round(size.getHeight() * scale)));
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    decoder.setMemorySizePolicy(ImageDecoder.MEMORY_POLICY_LOW_RAM);
                });
            } catch (IOException | RuntimeException ignored) {}
            final Bitmap result = bitmap;
            runOnUiThread(() -> {
                if (result != null && root != null && !libraryVisible && !editing) {
                    BitmapDrawable drawable = new BitmapDrawable(getResources(), result);
                    drawable.setGravity(Gravity.FILL);
                    root.setBackground(drawable);
                }
            });
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQUEST_CHARACTER_WALLPAPER && result == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                prefs.edit().putString(KEY_CHARACTER_WALLPAPER, uri.toString()).apply();
                loadCharacterWallpaper();
                Toast.makeText(this, "Papel de parede de personagem selecionado", Toast.LENGTH_SHORT).show();
            } catch (RuntimeException e) {
                Toast.makeText(this, "Não foi possível salvar o acesso à imagem", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void waitForApps(GridLayout grid, TextView loading) {
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (!libraryVisible || grid.getParent() == null) return;
                List<ApplicationInfo> ready = cachedApps;
                if (ready != null) {
                    loading.setVisibility(View.GONE);
                    addLibraryAppsInBatches(ready, grid, 0);
                } else {
                    handler.postDelayed(this, 80);
                }
            }
        }, 40);
    }

    // Adiciona poucos ícones por frame para evitar um congelamento quando
    // existem muitos aplicativos instalados.
    private void addLibraryAppsInBatches(List<ApplicationInfo> apps, GridLayout grid, int start) {
        if (!libraryVisible || grid.getParent() == null) return;
        int end = Math.min(start + 4, apps.size());
        for (int i = start; i < end; i++) {
            ApplicationInfo ai = apps.get(i);
            LinearLayout tile = (LinearLayout) appTile(ai,false,grid);
            tile.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this).setTitle(label(ai))
                    .setItems(new String[]{"Abrir","Desinstalar"},(d,w)->{
                        if(w==0) launch(ai.packageName); else uninstall(ai.packageName);
                    }).show();
                return true;
            });
            grid.addView(tile,tileParams());
        }
        if (end < apps.size()) handler.post(() -> addLibraryAppsInBatches(apps,grid,end));
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (!editing && !libraryVisible) {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                globalDownY = event.getY(); globalSwipeHandled = false;
            } else if (event.getAction() == MotionEvent.ACTION_MOVE) {
                float drag = globalDownY - event.getY();
                if (drag > dp(12) && root != null) root.setTranslationY(-Math.min(dp(54), drag * 0.22f));
            } else if (event.getAction() == MotionEvent.ACTION_UP) {
                float drag = globalDownY - event.getY();
                if (drag > dp(75)) { globalSwipeHandled = true; showLibrary(); return true; }
                if (root != null) root.animate().translationY(0f).setDuration(110).start();
            } else if (event.getAction() == MotionEvent.ACTION_CANCEL) {
                if (root != null) root.animate().translationY(0f).setDuration(110).start();
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @Override public void onBackPressed() { if(editing)showSettings(); else if(libraryVisible)closeLibrary(); else showHome(); }
}
