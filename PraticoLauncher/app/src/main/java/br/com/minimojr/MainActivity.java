package br.com.minimojr;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.LruCache;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.CheckBox;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.graphics.Insets;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.HapticFeedbackConstants;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.Collator;
import java.text.Normalizer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String PREFS = "launcher_settings";
    private static final String KEY_APPS = "home_apps";
    private static final String KEY_CLOCK = "clock_visible";
    private static final String EMPTY_SLOT = "-"; // posição sem aplicativo
    private static final int NAVY = Color.rgb(16, 16, 16);
    private static final int BLACK = Color.rgb(5, 5, 5);
    private static final int WHITE = Color.WHITE;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService appLoader = Executors.newSingleThreadExecutor();
    private volatile List<ApplicationInfo> cachedApps = null;
    private volatile boolean appLoadRunning = false;
    private SharedPreferences prefs;
    private LinearLayout root;
    private boolean editing = false;
    private boolean libraryVisible = false;
    private int draggedSlot = -1;
    private ScrollView editScroll;
    private static final int PICK_WALLPAPER = 1;
    // Fundo: "default" (imagem do app), "image" (escolhida) ou "color" (cor sólida).
    private static final String KEY_BACKGROUND = "background_mode";
    private static final String KEY_COLOR = "background_color";
    private static final String KEY_ICON_PX = "icon_size_px"; // 0 ou ausente = padrão
    private static final String KEY_TEXT_PX = "name_size_px";
    private static final int MIN_ICON_PX = 48, MIN_TEXT_PX = 10, MAX_TEXT_PX = 120;
    private static final int REQUEST_HOME_ROLE = 2;
    private boolean pickingSlot = false;
    private WebView guideView;
    private GuideReader guideReader;
    private ScrollView settingsScroll;
    private TextView dateView;
    // Atualiza a lista quando um app é instalado ou removido.
    private final android.content.BroadcastReceiver packageReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent.getData() == null) return;
            // Numa atualização o Android avisa "removido" e depois "adicionado": basta o segundo.
            if (Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())
                    && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
            String pkg = intent.getData().getSchemeSpecificPart();
            iconCache.remove(pkg); labelCache.remove(pkg);
            appLoader.execute(() -> {
                List<ApplicationInfo> result = installedApps();
                List<ApplicationInfo> previous = cachedApps;
                cachedApps = result;
                // Mudanças internas de um app não exigem redesenhar a tela.
                if (Intent.ACTION_PACKAGE_CHANGED.equals(intent.getAction()) && previous != null
                        && packageNames(previous).equals(packageNames(result))) return;
                handler.post(() -> {
                    if (isDestroyed()) return;
                    if (libraryVisible && refreshLibrary != null) refreshLibrary.run();
                    // A tela inicial só é redesenhada se o app estiver nela.
                    if (!onHome || !homePackages().contains(pkg)) return;
                    if (libraryVisible) homeStale = true; else showHome();
                });
            });
        }
    };
    private static final String WALLPAPER_FILE = "wallpaper.jpg";
    private Bitmap wallpaper;
    private View libraryView;
    private boolean onHome = false;
    private boolean homeStale = false;
    private Runnable refreshLibrary; // só existe enquanto a tela de apps está montada
    // Nomes e ícones em cache: cada um é lido do sistema fora da thread de interface.
    private final Map<String, String> labelCache = new ConcurrentHashMap<>();
    private final LruCache<String, Bitmap> iconCache = new LruCache<String, Bitmap>(
            (int) Math.min(Runtime.getRuntime().maxMemory() / 16, 12 * 1024 * 1024)) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    private static final float LIBRARY_SWIPE = 0.40f; // fração da largura da tela
    private float globalDownX, globalDownY;
    private boolean sideSwipe = false;
    private static final long SETTINGS_PRESS_MS = 2000;
    private float pressX, pressY;
    private boolean longPressFired = false;
    private final Runnable homeLongPress = this::openSettingsByLongPress;
    private EditText searchField;
    private TextView clockView;
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", new Locale("pt", "BR"));
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("EEEE, d 'de' MMMM", new Locale("pt", "BR"));
    private final android.content.BroadcastReceiver timeReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { updateClock(); }
    };

    private void updateClock() {
        if (clockView == null) return;
        TimeZone zone = TimeZone.getDefault();
        timeFormat.setTimeZone(zone); dateFormat.setTimeZone(zone);
        Date now = new Date();
        clockView.setText(timeFormat.format(now));
        dateView.setText(dateFormat.format(now));
    }

    @Override protected void onStart() {
        super.onStart();
        android.content.IntentFilter time = new android.content.IntentFilter(Intent.ACTION_TIME_TICK);
        time.addAction(Intent.ACTION_TIME_CHANGED);
        time.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(timeReceiver, time);
        updateClock();
    }

    @Override protected void onStop() {
        unregisterReceiver(timeReceiver); // nada roda com o launcher fora da tela
        if (guideReader != null) guideReader.pause();
        super.onStop();
    }

    // Ignora "Tamanho da fonte" e "Tamanho de exibição" do Android dentro do launcher.
    @Override protected void attachBaseContext(Context base) {
        android.content.res.Configuration config =
                new android.content.res.Configuration(base.getResources().getConfiguration());
        config.fontScale = 1f;
        config.densityDpi = android.util.DisplayMetrics.DENSITY_DEVICE_STABLE; // densidade de fábrica
        super.attachBaseContext(base.createConfigurationContext(config));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(NAVY);
        getWindow().setNavigationBarColor(NAVY);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        android.content.IntentFilter packages = new android.content.IntentFilter();
        packages.addAction(Intent.ACTION_PACKAGE_ADDED);
        packages.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packages.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packages.addDataScheme("package");
        registerReceiver(packageReceiver, packages);
        showHome();
        loadWallpaper(); // antes da lista de apps, para aparecer logo
        preloadApps();
        if (state == null) requestDefaultLauncher();
    }

    // Pede ao Android para usar o MinimoJr como tela inicial padrão.
    private void requestDefaultLauncher() {
        RoleManager roles = getSystemService(RoleManager.class);
        if (roles == null || !roles.isRoleAvailable(RoleManager.ROLE_HOME) || roles.isRoleHeld(RoleManager.ROLE_HOME)) return;
        try { startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), REQUEST_HOME_ROLE); }
        catch (Exception ignored) {} // continua disponível nas configurações
    }

    private boolean isDefaultLauncher() {
        RoleManager roles = getSystemService(RoleManager.class);
        return roles != null && roles.isRoleHeld(RoleManager.ROLE_HOME);
    }

    private void openDefaultLauncherSettings() {
        try { startActivity(new Intent(Settings.ACTION_HOME_SETTINGS)); }
        catch (Exception e) { Toast.makeText(this, "Abra Configurações > Apps padrão > App de início", Toast.LENGTH_LONG).show(); }
    }

    // Botão Home: volta sempre para a tela inicial.
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!intent.hasCategory(Intent.CATEGORY_HOME)) return;
        if (libraryVisible) closeLibrary(); else if (!onHome) showHome();
    }

    @Override protected void onDestroy() {
        unregisterReceiver(packageReceiver);
        if (guideReader != null) guideReader.release();
        appLoader.shutdownNow();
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
    private void touchFeedback(View view, int radiusDp) {
        view.setForeground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x50888888), null, bg(WHITE, 0, 0, radiusDp)));
    }
    private TextView header(String title, String subtitle) {
        TextView t = text(title, 28, WHITE, true);
        if (!subtitle.isEmpty()) {
            android.text.SpannableString value = new android.text.SpannableString(title + "\n" + subtitle);
            int from = title.length() + 1, to = value.length();
            value.setSpan(new android.text.style.RelativeSizeSpan(0.5f), from, to, 0);
            value.setSpan(new android.text.style.ForegroundColorSpan(0xFFB8B8B8), from, to, 0);
            t.setText(value);
        }
        t.setGravity(Gravity.START); t.setPadding(dp(6), dp(14), dp(6), dp(16));
        return t;
    }
    private TextView pill(String label, Runnable action) {
        TextView t = text(label, 17, BLACK, true);
        t.setBackground(bg(WHITE, 0, 0, 28)); t.setMinHeight(dp(52));
        t.setOnClickListener(v -> action.run());
        touchFeedback(t, 28);
        return t;
    }
    private LinearLayout.LayoutParams pillParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(4), dp(10), dp(4), dp(2)); return p;
    }
    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l;
    }
    private void base(int color) {
        // setContentView remove também a biblioteca sobreposta.
        libraryView = null; refreshLibrary = null; onHome = false; homeStale = false; pickingSlot = false; searchField = null;
        root = column(); root.setBackgroundColor(color); root.setPadding(dp(14), dp(12), dp(14), dp(12));
        applyInsets(root);
        setContentView(root);
        root.requestApplyInsets();
        if (guideReader != null) { guideReader.release(); guideReader = null; }
        if (guideView != null) { // a página anterior já saiu da tela
            if (guideView.getParent() != null) ((ViewGroup) guideView.getParent()).removeView(guideView);
            guideView.destroy(); guideView = null;
        }
    }
    private List<ApplicationInfo> installedApps() {
        PackageManager pm = getPackageManager();
        Map<String, ApplicationInfo> found = new java.util.HashMap<>();
        for (String category : new String[]{Intent.CATEGORY_INFO, Intent.CATEGORY_LAUNCHER}) {
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (android.content.pm.ResolveInfo r : pm.queryIntentActivities(main, 0))
                found.put(r.activityInfo.packageName, r.activityInfo.applicationInfo);
        }
        found.remove(getPackageName());
        List<ApplicationInfo> out = new ArrayList<>(found.values());
        for (ApplicationInfo ai : out) label(ai);
        Collator collator = Collator.getInstance(new Locale("pt", "BR"));
        Collections.sort(out, (a,b) -> collator.compare(label(a), label(b)));
        return out;
    }
    private static java.util.Set<String> packageNames(List<ApplicationInfo> apps) {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (ApplicationInfo ai : apps) names.add(ai.packageName);
        return names;
    }
    // Usa a lista já carregada; o aviso de instalação/remoção a mantém atualizada.
    private List<ApplicationInfo> apps() {
        List<ApplicationInfo> ready = cachedApps;
        return ready != null ? ready : installedApps();
    }
    private String label(ApplicationInfo ai) {
        String value = labelCache.get(ai.packageName);
        if (value == null) {
            value = getPackageManager().getApplicationLabel(ai).toString();
            labelCache.put(ai.packageName, value);
        }
        return value;
    }
    private List<String> homePackages() {
        String raw = prefs.getString(KEY_APPS, ""); List<String> list = new ArrayList<>();
        if (!raw.isEmpty()) for (String s : raw.split("\\n")) if (!s.trim().isEmpty()) list.add(s.trim());
        if (list.isEmpty()) {
            List<ApplicationInfo> apps = apps();
            for (int i=0; i<Math.min(6, apps.size()); i++) list.add(apps.get(i).packageName);
            savePackages(list);
        }
        return list;
    }
    private void savePackages(List<String> list) { prefs.edit().putString(KEY_APPS, String.join("\n", list)).apply(); }

    private void showHome() {
        editing = false; libraryVisible = false; base(BLACK);
        onHome = true;
        applyWallpaper();
        if (prefs.getBoolean(KEY_CLOCK, true)) {
            LinearLayout panel = column(); panel.setGravity(Gravity.CENTER); 
            panel.setBackground(bg(0xC0101010, 0x33FFFFFF, 1, 24));
            clockView = text("--:--", 54, WHITE, true);
            // Em dp: o tamanho da fonte do sistema não estoura a altura fixa do painel.
            clockView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 88);
            clockView.setIncludeFontPadding(false); panel.addView(clockView, new LinearLayout.LayoutParams(-1, -2));
            dateView = text("", 15, 0xFFD0D0D0, false);
            panel.addView(dateView, new LinearLayout.LayoutParams(-1, -2));
            panel.setLongClickable(true); // o toque de 2s aqui oculta o relógio, não abre as configurações
            panel.setOnTouchListener(longPressListener(2000, () -> { prefs.edit().putBoolean(KEY_CLOCK, false).apply(); showHome(); }));
            root.addView(panel, new LinearLayout.LayoutParams(-1, dp(145)));
            updateClock();
        } else clockView = null;
        View gapTop = new View(this); root.addView(gapTop, new LinearLayout.LayoutParams(-1, dp(12)));
        GridLayout grid = new GridLayout(this); grid.setColumnCount(2); grid.setUseDefaultMargins(false);
        List<String> packages = homePackages();
        for (String pkg : packages) {
            ApplicationInfo ai = findApp(pkg);
            if (ai != null) grid.addView(appTile(ai, false, grid), tileParams());
            else { // mantém o lugar, para os demais não mudarem de posição
                View gap = emptyTile(); gap.setVisibility(View.INVISIBLE); grid.addView(gap, tileParams());
            }
        }
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(false); scroll.addView(grid);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private GridLayout.LayoutParams tileParams() {
        GridLayout.LayoutParams p = new GridLayout.LayoutParams();
        // Largura fixa: as duas colunas ficam iguais, mesmo com um só app.
        p.width = cellWidth(); p.height = GridLayout.LayoutParams.WRAP_CONTENT;
        p.setMargins(dp(4), dp(5), dp(4), dp(5)); return p;
    }
    // Metade da largura útil (descontadas as margens da tela e da célula).
    private int cellWidth() { return (getResources().getDisplayMetrics().widthPixels - dp(28)) / 2 - dp(8); }
    private int iconSize() {
        int custom = prefs.getInt(KEY_ICON_PX, 0);
        return custom > 0 ? Math.min(custom, maxIconSize()) : defaultIconSize();
    }
    private int defaultIconSize() { return Math.min(dp(136), cellWidth() - dp(8)); }
    // Maior ícone que cabe nas duas colunas da tela de apps (que tem o índice ao lado).
    private int maxIconSize() {
        return (getResources().getDisplayMetrics().widthPixels - dp(28 + 28 + 8 + 8)) / 2 - dp(8);
    }
    private int defaultNameSize() {
        return Math.round(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 17,
                getResources().getDisplayMetrics()));
    }
    private int nameSize() {
        int custom = prefs.getInt(KEY_TEXT_PX, 0);
        return custom > 0 ? custom : defaultNameSize();
    }
    // Nome sempre com duas linhas de altura, para todas as linhas da grade ficarem alinhadas.
    private void styleName(TextView name) {
        name.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, nameSize());
        name.setLines(2); name.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
    }
    private View appTile(ApplicationInfo ai, boolean editMode, GridLayout parent) {
        LinearLayout tile = column(); tile.setGravity(Gravity.CENTER); tile.setPadding(dp(4), dp(6), dp(4), dp(6));
        tile.setBackground(bg(editMode ? 0xFF202020 : 0x00000000, editMode ? 0xFFFFFFFF : 0x00000000, editMode ? 2 : 0, 14));
        ImageView image = new ImageView(this); image.setImageBitmap(loadIcon(ai));
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        tile.addView(image, new LinearLayout.LayoutParams(iconSize(), iconSize()));
        TextView name = text(label(ai), 17, WHITE, true); styleName(name);
        if (!editMode && !backgroundMode().equals("color")) name.setShadowLayer(dp(3), 0, dp(1), 0xFF000000);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2); np.topMargin = dp(4); tile.addView(name, np);
        if (editMode) {
            tile.setOnLongClickListener(v -> {
                draggedSlot = parent.indexOfChild(v);
                ClipData data = ClipData.newPlainText("package", ai.packageName);
                v.startDragAndDrop(data, new View.DragShadowBuilder(v), v, 0); return true;
            });
            setupSlot(tile, parent, false);
        } else {
            tile.setOnClickListener(v -> launch(ai.packageName));
            touchFeedback(tile, 14);
            tile.setOnLongClickListener(v -> { showAppActions(ai, false); return true; });
        }
        return tile;
    }

    // Na edição: toque abre as opções do slot; soltar um app aqui o reposiciona.
    private void setupSlot(View tile, GridLayout parent, boolean empty) {
        tile.setOnClickListener(v -> {
            int slot = parent.indexOfChild(v);
            if (empty) showAppPicker(slot); else showSlotActions(slot);
        });
        tile.setOnDragListener((v,event) -> {
            if (event.getAction() == DragEvent.ACTION_DRAG_ENTERED) v.setAlpha(0.55f);
            else if (event.getAction() == DragEvent.ACTION_DRAG_EXITED || event.getAction() == DragEvent.ACTION_DRAG_ENDED) v.setAlpha(1f);
            else if (event.getAction() == DragEvent.ACTION_DROP) {
                v.setAlpha(1f); reorder(draggedSlot, parent.indexOfChild(v));
            }
            return true;
        });
    }

    private View emptyTile() {
        LinearLayout tile = column(); tile.setGravity(Gravity.CENTER); tile.setPadding(dp(4), dp(6), dp(4), dp(6));
        tile.setBackground(bg(0xFF121212, 0xFF5A5A5A, 1, 14));
        tile.addView(text("+", 40, 0xFF9E9E9E, false), new LinearLayout.LayoutParams(iconSize(), iconSize()));
        TextView name = text("Vazio", 17, 0xFF9E9E9E, true); styleName(name);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2); np.topMargin = dp(4); tile.addView(name, np);
        return tile;
    }

    private void showSlotActions(int slot) {
        ApplicationInfo ai = findApp(homePackages().get(slot));
        if (ai == null) return;
        new AlertDialog.Builder(this).setTitle(label(ai))
            .setItems(new String[]{"Substituir", "Limpar slot"}, (d,which) -> {
                if (which == 0) showAppPicker(slot);
                else { List<String> l = homePackages(); l.set(slot, EMPTY_SLOT); savePackages(l); refreshEditHome(); }
            }).show();
    }

    private void reorder(int from, int to) {
        List<String> list = homePackages();
        if (from < 0 || to < 0 || from >= list.size() || to >= list.size() || from == to) return;
        if (findApp(list.get(to)) == null) Collections.swap(list, from, to); // slot vazio: move sem deslocar os outros
        else list.add(to, list.remove(from));
        savePackages(list); refreshEditHome();
    }

    // Redesenha a edição sem voltar a rolagem para o topo.
    private void refreshEditHome() {
        int y = editScroll == null ? 0 : editScroll.getScrollY();
        showEditHome();
        ScrollView scroll = editScroll;
        scroll.post(() -> scroll.scrollTo(0, y));
    }
    private ApplicationInfo findApp(String pkg) {
        try { return getPackageManager().getApplicationInfo(pkg, 0); } catch (Exception e) { return null; }
    }
    private void launch(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) startActivity(i); else Toast.makeText(this, "Aplicativo indisponível", Toast.LENGTH_SHORT).show();
    }
    // Janela do toque longo num ícone, igual na tela inicial e na tela de apps.
    private void showAppActions(ApplicationInfo ai, boolean fromLibrary) {
        android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        LinearLayout card = column(); card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(bg(0xFF18181A, 0x33FFFFFF, 1, 28));
        card.setPadding(dp(20), dp(24), dp(20), dp(20));
        ImageView icon = new ImageView(this); icon.setImageBitmap(loadIcon(ai));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        card.addView(icon, new LinearLayout.LayoutParams(dp(80), dp(80)));
        TextView name = text(label(ai), 22, WHITE, true);
        name.setMaxLines(2); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(0, dp(12), 0, dp(12));
        card.addView(name, new LinearLayout.LayoutParams(-1, -2));

        card.addView(pill("Abrir", () -> {
            dialog.dismiss();
            if (fromLibrary) openFromLibrary(ai.packageName); else launch(ai.packageName);
        }), pillParams());
        TextView info = pill("Informações do app", () -> { dialog.dismiss(); openAppInfo(ai.packageName); });
        info.setTextColor(WHITE);
        info.setBackground(bg(0xFF2C2C2E, 0x55FFFFFF, 1, 28));
        card.addView(info, pillParams());

        ScrollView scroll = new ScrollView(this); scroll.addView(card);
        dialog.setContentView(scroll);
        dialog.show();
        android.view.Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setLayout(Math.min(dp(360), getResources().getDisplayMetrics().widthPixels - dp(48)),
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    // Abre a tela "Informações do app" do próprio Android.
    private void openAppInfo(String pkg) {
        hideKeyboard();
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", pkg, null)));
        } catch (Exception e) {
            Toast.makeText(this, "Não foi possível abrir as informações", Toast.LENGTH_SHORT).show();
        }
    }
    private void clearFromHome(String pkg) {
        List<String> l = homePackages(); int slot = l.indexOf(pkg);
        if (slot >= 0) { l.set(slot, EMPTY_SLOT); savePackages(l); }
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
    private void openSettingsByLongPress() {
        if (!onHome || libraryVisible) return;
        longPressFired = true;
        // Cancela o gesto em andamento nas views da tela inicial.
        long now = android.os.SystemClock.uptimeMillis();
        MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0, 0, 0);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
        root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        showSettings();
    }

    // Ícones e relógio têm ação própria de toque longo.
    private boolean hitsLongClickable(View view, float x, float y) {
        if (view.getVisibility() != View.VISIBLE) return false;
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        if (x < at[0] || x >= at[0] + view.getWidth() || y < at[1] || y >= at[1] + view.getHeight()) return false;
        if (view.isLongClickable()) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
                if (hitsLongClickable(group.getChildAt(i), x, y)) return true;
        }
        return false;
    }

    @Override protected void onPause() {
        handler.removeCallbacks(homeLongPress);
        super.onPause();
    }

    private void showSettings() {
        editing = false; libraryVisible = false; base(NAVY);
        ScrollView scroll = new ScrollView(this); settingsScroll = scroll; LinearLayout list = column(); scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        root = list; // as opções entram na área rolável
        root.addView(header("Configurações", "Deixe o MinimoJr do seu jeito"));

        addSection("Tela inicial");
        addSetting("Editar tela inicial", "Reorganize, substitua ou limpe os slots", this::showEditHome);
        addSetting("Configurar aplicativos principais", "Escolha quais aplicativos aparecem", this::showAppPicker);
        addSetting("Restaurar painel superior", "Reativar o relógio digital", () -> { prefs.edit().putBoolean(KEY_CLOCK,true).apply(); Toast.makeText(this,"Painel restaurado",Toast.LENGTH_SHORT).show(); });

        addSection("Aparência");
        addSetting("Papel de parede", "Padrão, imagem ou cor sólida", this::showWallpaperOptions);
        addSetting("Tamanho dos ícones", "Atual: " + iconSize() + " px",
                () -> askSize("Tamanho dos ícones (px)", KEY_ICON_PX, iconSize(), MIN_ICON_PX, maxIconSize()));
        addSetting("Tamanho dos textos", "Atual: " + nameSize() + " px",
                () -> askSize("Tamanho dos nomes dos apps (px)", KEY_TEXT_PX, nameSize(), MIN_TEXT_PX, MAX_TEXT_PX));

        addSection("Aplicativos");
        addSetting("Biblioteca de aplicativos", "Ver todos os aplicativos instalados", this::showLibrary);

        addSection("Sistema");
        addSetting("Launcher padrão", isDefaultLauncher() ? "O MinimoJr já é o padrão" : "Definir o MinimoJr como tela inicial", this::openDefaultLauncherSettings);

        // Recria a tela do zero (apps, ícones e papel de parede); as preferências ficam salvas.
        addSetting("Recarregar o app", "Reinicia o MinimoJr sem apagar seus dados", () -> {
            Toast.makeText(this, "Recarregando...", Toast.LENGTH_SHORT).show();
            recreate();
        });

        addSection("Ajuda");
        addSetting("Guia Fácil do WhatsApp", "Passo a passo com ilustrações", this::showGuide);

        addSection("Sobre");
        addSetting("Sobre", "MinimoJr 1.0.19", () -> new AlertDialog.Builder(this).setMessage("MinimoJr\nVersão 1.0.19\nJava nativo • Android 10+").setPositiveButton("OK",null).show());

        root.addView(pill("Voltar à tela inicial", this::showHome), pillParams());
    }
    // Página incluída no app (assets); o botão "Sair" fica fora dela, sempre visível.
    private void showGuide() {
        base(NAVY);
        try {
            WebView web = new WebView(this);
            web.getSettings().setJavaScriptEnabled(true); // usado pelo zoom das ilustrações
            web.getSettings().setAllowFileAccess(false);
            GuideReader reader = new GuideReader(this, web, this::showSettings);
            web.setWebViewClient(new WebViewClient() { // os links internos ficam no app
                @Override public void onPageFinished(WebView view, String url) { reader.pageReady(); }
            });
            guideReader = reader;
            setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC); // botões de volume ajustam a voz
            web.loadUrl("file:///android_asset/guia_whatsapp.html");
            guideView = web;
            root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
            root.addView(reader.controls());
        } catch (Exception e) { // WebView do sistema desativado ou em atualização
            showSettings();
            Toast.makeText(this, "Não foi possível abrir o guia", Toast.LENGTH_SHORT).show();
        }
    }

    private void backFromGuide() {
        WebView web = guideView;
        web.evaluateJavascript("(function(){var m=document.getElementById('zoomModal');"
                + "if(m&&m.classList.contains('open')){document.getElementById('btnZoomClose').click();return true}"
                + "return false})()", closed -> { if (!"true".equals(closed) && guideView == web) showSettings(); });
    }

    // O valor fica salvo nas preferências do aparelho.
    private void askSize(String title, String key, int current, int min, int max) {
        EditText field = new EditText(this);
        field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4)});
        field.setText(String.valueOf(current));
        field.setSelectAllOnFocus(true);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title)
            .setMessage("Digite um valor de " + min + " a " + max)
            .setView(field)
            .setPositiveButton("Salvar", null)
            .setNeutralButton("Padrão", (d, which) -> saveSize(key, 0))
            .setNegativeButton("Cancelar", null).create();
        dialog.show();
        // Definido depois do show() para a janela não fechar com valor inválido.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int value;
            try { value = Integer.parseInt(field.getText().toString()); }
            catch (NumberFormatException e) { value = -1; }
            if (value < min || value > max) { field.setError("Use de " + min + " a " + max); return; }
            dialog.dismiss();
            saveSize(key, value);
        });
    }
    private void saveSize(String key, int value) {
        prefs.edit().putInt(key, value).apply();
        iconCache.evictAll(); // os ícones são redesenhados no novo tamanho
        int y = settingsScroll.getScrollY();
        showSettings();
        ScrollView scroll = settingsScroll;
        scroll.post(() -> scroll.scrollTo(0, y));
    }
    private void addSection(String title) {
        TextView t = text(title.toUpperCase(new Locale("pt", "BR")), 13, 0xFFB8B8B8, true);
        t.setGravity(Gravity.START); t.setLetterSpacing(0.1f); t.setPadding(dp(8), dp(14), dp(8), dp(8));
        root.addView(t);
    }
    private void addSetting(String title, String subtitle, Runnable action) {
        LinearLayout item=new LinearLayout(this); item.setGravity(Gravity.CENTER_VERTICAL); item.setPadding(dp(18),dp(14),dp(16),dp(14));
        item.setBackground(bg(0xFF1C1C1E,0x22FFFFFF,1,20));
        LinearLayout labels=column();
        TextView t=text(title,18,WHITE,true); t.setGravity(Gravity.START); labels.addView(t);
        if (!subtitle.isEmpty()) { TextView s=text(subtitle,14,0xFFB8B8B8,false); s.setGravity(Gravity.START); labels.addView(s); }
        item.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
        item.addView(text("›",26,0xFFB8B8B8,false));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2); p.bottomMargin=dp(10); root.addView(item,p); item.setOnClickListener(v->action.run()); touchFeedback(item, 20);
    }

    // Lista com pesquisa. slot < 0: marca os apps principais; slot >= 0: escolhe o app daquele slot.
    private void showAppPicker() { showAppPicker(-1); }
    private void showAppPicker(int slot) {
        base(NAVY);
        pickingSlot = slot >= 0;
        root.setFocusableInTouchMode(true);
        root.addView(header(slot < 0 ? "Adicionar apps" : "Escolher app",
                slot < 0 ? "Marque o que aparece na tela inicial" : "Toque para colocar no slot"));
        EditText search = searchBar(); searchField = search;
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(52));
        sp.setMargins(dp(4), 0, dp(4), dp(10)); root.addView(search, sp);

        List<ApplicationInfo> all = apps();
        List<String> marked = homePackages();
        List<ApplicationInfo> shown = new ArrayList<>(all);
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int position) { return shown.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View row, ViewGroup parent) {
                Holder h;
                if (row == null) {
                    LinearLayout box = new LinearLayout(MainActivity.this);
                    box.setGravity(Gravity.CENTER_VERTICAL); box.setPadding(dp(14), dp(10), dp(10), dp(10));
                    h = new Holder();
                    h.image = new ImageView(MainActivity.this);
                    box.addView(h.image, new LinearLayout.LayoutParams(dp(44), dp(44)));
                    h.name = text("", 18, WHITE, false);
                    h.name.setGravity(Gravity.START); h.name.setPadding(dp(14), 0, dp(8), 0);
                    box.addView(h.name, new LinearLayout.LayoutParams(0, -2, 1));
                    if (slot < 0) {
                        h.check = new CheckBox(MainActivity.this);
                        h.check.setButtonTintList(android.content.res.ColorStateList.valueOf(WHITE));
                        h.check.setClickable(false); h.check.setFocusable(false);
                        box.addView(h.check);
                    }
                    box.setTag(h);
                    row = box;
                } else h = (Holder) row.getTag();
                ApplicationInfo ai = shown.get(position);
                boolean selected = marked.contains(ai.packageName);
                row.setBackground(bg(selected ? 0xFF2C2C2E : 0xFF1C1C1E, selected ? 0x88FFFFFF : 0x22FFFFFF, 1, 18));
                h.name.setText(label(ai));
                if (h.check != null) h.check.setChecked(selected);
                bindIcon(h, ai);
                return row;
            }
        };
        ListView list = new ListView(this);
        list.setDivider(new ColorDrawable(Color.TRANSPARENT)); list.setDividerHeight(dp(8));
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, v, position, id) -> {
            String chosen = shown.get(position).packageName;
            if (slot >= 0) { hideKeyboard(); putInSlot(slot, chosen); refreshEditHome(); return; }
            List<String> l = homePackages();
            if (l.contains(chosen)) clearFromHome(chosen);
            else {
                int free = l.indexOf(EMPTY_SLOT);
                if (free >= 0) l.set(free, chosen); else l.add(chosen);
                savePackages(l);
            }
            marked.clear(); marked.addAll(homePackages());
            adapter.notifyDataSetChanged();
        });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView empty = text("Nenhum aplicativo encontrado", 15, 0xFFB8B8B8, false);
        empty.setVisibility(View.GONE); root.addView(empty, new LinearLayout.LayoutParams(-1, dp(48)));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence c, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable value) {
                String wanted = normalize(value.toString());
                shown.clear();
                for (ApplicationInfo ai : all) if (normalize(label(ai)).contains(wanted)) shown.add(ai);
                adapter.notifyDataSetChanged(); list.setSelection(0);
                empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
            }
        });
        root.addView(pill(slot < 0 ? "Concluir" : "Cancelar", () -> {
            hideKeyboard();
            if (slot < 0) showSettings(); else refreshEditHome();
        }), pillParams());
        root.requestFocus();
    }

    private void putInSlot(int slot, String chosen) {
        List<String> l = homePackages();
        int current = l.indexOf(chosen);
        // Se o app já está em outro slot, os dois trocam de lugar (sem duplicar).
        if (current >= 0) l.set(current, l.get(slot));
        l.set(slot, chosen);
        savePackages(l);
    }
    private void showEditHome() {
        editing=true; base(BLACK);
        root.addView(header("Editar tela inicial","Toque para substituir ou limpar. Segure e arraste para mover."));
        GridLayout grid=new GridLayout(this); grid.setColumnCount(2);
        for(String pkg:homePackages()){ApplicationInfo ai=findApp(pkg);if(ai!=null)grid.addView(appTile(ai,true,grid),tileParams());else{View gap=emptyTile();setupSlot(gap,grid,true);grid.addView(gap,tileParams());}}
        ScrollView scroll=new ScrollView(this); editScroll=scroll; scroll.addView(grid); root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        root.addView(pill("Concluir edição", this::showSettings), pillParams());
    }
    private void showWallpaperOptions() {
        new AlertDialog.Builder(this).setTitle("Papel de parede")
            .setItems(new String[]{"Padrão do MinimoJr", "Escolher imagem", "Cor sólida"}, (d,which) -> {
                if (which == 0) useDefaultWallpaper(); else if (which == 1) pickWallpaper(); else chooseSolidColor();
            }).show();
    }
    private String backgroundMode() {
        // Quem já tinha escolhido uma imagem em versão anterior continua com ela.
        boolean custom = new File(getFilesDir(), WALLPAPER_FILE).exists();
        return prefs.getString(KEY_BACKGROUND, custom ? "image" : "default");
    }
    // Só cores escuras, para os textos brancos continuarem visíveis.
    private void chooseSolidColor() {
        String[] names = {"Preto", "Grafite", "Azul noite", "Verde escuro", "Vinho", "Roxo escuro"};
        int[] colors = {0xFF000000, 0xFF1E1E20, 0xFF0F1A30, 0xFF10281C, 0xFF351018, 0xFF23143A};
        LinearLayout list = column(); list.setPadding(dp(20), dp(8), dp(20), dp(8));
        ScrollView scroll = new ScrollView(this); scroll.addView(list);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Cor sólida").setView(scroll)
            .setNegativeButton("Cancelar", null).create();
        for (int i = 0; i < names.length; i++) {
            int color = colors[i];
            LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(0, dp(8), 0, dp(8));
            View swatch = new View(this); swatch.setBackground(bg(color, 0x99FFFFFF, 1, 18));
            row.addView(swatch, new LinearLayout.LayoutParams(dp(36), dp(36)));
            TextView name = text(names[i], 18, WHITE, false); name.setPadding(dp(16), 0, 0, 0); row.addView(name);
            row.setOnClickListener(v -> {
                prefs.edit().putString(KEY_BACKGROUND, "color").putInt(KEY_COLOR, color).apply();
                wallpaper = null;
                appLoader.execute(() -> new File(getFilesDir(), WALLPAPER_FILE).delete());
                Toast.makeText(this, "Cor aplicada", Toast.LENGTH_SHORT).show();
                dialog.dismiss();
            });
            list.addView(row);
        }
        dialog.show();
    }
    private void useDefaultWallpaper() {
        prefs.edit().putString(KEY_BACKGROUND, "default").apply();
        appLoader.execute(() -> new File(getFilesDir(), WALLPAPER_FILE).delete());
        loadWallpaper();
        Toast.makeText(this, "Papel de parede padrão aplicado", Toast.LENGTH_SHORT).show();
    }
    // O seletor do sistema entrega só a imagem escolhida, sem pedir permissão de armazenamento.
    private void pickWallpaper() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try { startActivityForResult(i, PICK_WALLPAPER); }
        catch (Exception e) { Toast.makeText(this, "Nenhum seletor de imagens disponível", Toast.LENGTH_SHORT).show(); }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_WALLPAPER || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        appLoader.execute(() -> {
            // Guarda uma cópia reduzida: continua funcionando se a foto original for apagada.
            File temp = new File(getFilesDir(), WALLPAPER_FILE + ".tmp");
            try {
                Bitmap b = decodeForScreen(ImageDecoder.createSource(getContentResolver(), uri));
                try (OutputStream out = new FileOutputStream(temp)) {
                    if (!b.compress(Bitmap.CompressFormat.JPEG, 92, out)) throw new java.io.IOException();
                }
                if (!temp.renameTo(new File(getFilesDir(), WALLPAPER_FILE))) throw new java.io.IOException();
                handler.post(() -> {
                    prefs.edit().putString(KEY_BACKGROUND, "image").apply();
                    setWallpaperBitmap(b, "Papel de parede aplicado");
                });
            } catch (Exception | OutOfMemoryError e) {
                temp.delete();
                handler.post(() -> Toast.makeText(this, "Não foi possível usar essa imagem", Toast.LENGTH_SHORT).show());
            }
        });
    }
    // Decodifica já no tamanho da tela, para não manter a foto inteira na memória.
    private Bitmap decodeForScreen(ImageDecoder.Source source) throws java.io.IOException {
        android.util.DisplayMetrics screen = getResources().getDisplayMetrics();
        int width = screen.widthPixels, height = screen.heightPixels;
        return ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            float scale = Math.min(1f, Math.max((float) width / w, (float) height / h));
            decoder.setTargetSize(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            decoder.setMemorySizePolicy(ImageDecoder.MEMORY_POLICY_LOW_RAM);
        });
    }
    private void loadWallpaper() {
        String mode = backgroundMode();
        if (mode.equals("color")) return;
        appLoader.execute(() -> {
            File file = new File(getFilesDir(), WALLPAPER_FILE);
            try {
                ImageDecoder.Source source = mode.equals("image") && file.exists()
                        ? ImageDecoder.createSource(file)
                        : ImageDecoder.createSource(getResources(), R.drawable.wallpaper_default);
                Bitmap b = decodeForScreen(source);
                handler.post(() -> setWallpaperBitmap(b, null));
            } catch (Exception | OutOfMemoryError ignored) {}
        });
    }
    private void setWallpaperBitmap(Bitmap b, String message) {
        if (isDestroyed()) return;
        wallpaper = b;
        if (onHome) applyWallpaper();
        if (message != null) Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
    // Preenche a tela cortando as sobras, sem distorcer a imagem.
    private void applyWallpaper() {
        if (backgroundMode().equals("color")) {
            root.setBackgroundColor(prefs.getInt(KEY_COLOR, BLACK)); return;
        }
        if (wallpaper == null) return;
        Bitmap image = wallpaper;
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        Rect crop = new Rect(); // reaproveitado a cada quadro
        root.setBackground(new Drawable() {
            @Override public void draw(Canvas canvas) {
                Rect area = getBounds();
                float scale = Math.max((float) area.width() / image.getWidth(), (float) area.height() / image.getHeight());
                int w = Math.round(area.width() / scale), h = Math.round(area.height() / scale);
                int left = (image.getWidth() - w) / 2, top = (image.getHeight() - h) / 2;
                crop.set(left, top, left + w, top + h);
                canvas.drawBitmap(image, crop, area, paint);
            }
            @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
            @Override public int getOpacity() { return PixelFormat.OPAQUE; }
        });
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
            // Deixa prontos só os ícones da primeira tela.
            for (int i = 0; i < Math.min(8, result.size()); i++) loadIcon(result.get(i));
        });
    }

    // A biblioteca entra pela direita, por cima da tela atual. Só a posição é animada.
    private void showLibrary() {
        if (!onHome) showHome(); // o papel de parede fica atrás da transparência
        removeLibrary();
        libraryVisible = true;

        LinearLayout page = column();
        page.setBackgroundColor(0xB30A0A0A); // cerca de 70% de opacidade
        page.setPadding(dp(14), dp(12), dp(14), dp(12));
        EditText search = searchBar();
        searchField = search;
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(search, new LinearLayout.LayoutParams(0, dp(52), 1));
        TextView more = text("•••", 18, WHITE, true);
        more.setBackground(bg(0xFF1B1B1B, 0xFF5A5A5A, 1, 26));
        more.setContentDescription("Configurações");
        touchFeedback(more, 26);
        more.setOnClickListener(v -> { hideKeyboard(); showSettings(); });
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(dp(52), dp(52));
        mp.leftMargin = dp(8); top.addView(more, mp);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.setMargins(dp(4), dp(4), dp(4), dp(8));
        page.addView(top, tp);
        page.setFocusableInTouchMode(true); // evita abrir o teclado sozinho

        // GridView cria apenas os itens visíveis e os reaproveita na rolagem.
        GridView grid = new GridView(this);
        grid.setNumColumns(2);
        grid.setHorizontalSpacing(dp(8));
        grid.setVerticalSpacing(dp(10));
        grid.setPadding(dp(4), dp(5), dp(4), dp(5)); // mesmas margens da tela inicial
        grid.setClipToPadding(false);
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        grid.setVerticalScrollBarEnabled(false);
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL) hideKeyboard();
            }
            @Override public void onScroll(AbsListView view, int first, int visible, int total) {}
        });

        // Letra grande no centro enquanto o índice está sendo tocado.
        TextView bubble = text("", 40, WHITE, true);
        bubble.setBackground(bg(0xF0262626, WHITE, 1, 16));
        bubble.setVisibility(View.GONE);
        AlphabetIndexView index = new AlphabetIndexView(this, new AlphabetIndexView.Listener() {
            @Override public void onLetter(char letter) {
                hideKeyboard();
                bubble.setText(String.valueOf(letter));
                bubble.setVisibility(View.VISIBLE);
                LibraryAdapter adapter = (LibraryAdapter) grid.getAdapter();
                if (adapter == null || adapter.getCount() == 0) return;
                grid.smoothScrollBy(0, 0); // interrompe a rolagem em andamento
                grid.setSelection(adapter.positionFor(letter));
            }
            @Override public void onRelease() { bubble.setVisibility(View.GONE); }
        });

        LinearLayout row = new LinearLayout(this);
        row.addView(grid, new LinearLayout.LayoutParams(0, -1, 1));
        row.addView(index, new LinearLayout.LayoutParams(dp(28), -1));
        FrameLayout area = new FrameLayout(this);
        area.addView(row, new FrameLayout.LayoutParams(-1, -1));
        area.addView(bubble, new FrameLayout.LayoutParams(dp(88), dp(88), Gravity.CENTER));
        page.addView(area, new LinearLayout.LayoutParams(-1,0,1));

        TextView empty = text("Nenhum aplicativo encontrado",14,0xFFBDBDBD,false);
        empty.setVisibility(View.GONE);
        page.addView(empty, new LinearLayout.LayoutParams(-1,dp(36)));

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence c, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable value) { filterLibrary(grid, index, empty); }
        });
        // Botão "buscar" do teclado abre o primeiro resultado.
        search.setOnEditorActionListener((v, action, event) -> {
            LibraryAdapter adapter = (LibraryAdapter) grid.getAdapter();
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            if (adapter != null && adapter.getCount() > 0 && search.length() > 0)
                openFromLibrary(adapter.getItem(0).packageName);
            return true;
        });

        TextView loading = text("Carregando aplicativos...",14,0xFFBDBDBD,false);
        page.addView(loading, new LinearLayout.LayoutParams(-1,dp(36)));

        page.addView(pill("Voltar", this::closeLibrary), pillParams());

        page.setOnTouchListener((v,e) -> {
            if (e.getAction()==MotionEvent.ACTION_UP && e.getY()<v.getPaddingTop()+dp(18)) closeLibrary();
            return true;
        });

        List<ApplicationInfo> ready = cachedApps;
        if (ready != null) {
            loading.setVisibility(View.GONE);
            bindLibrary(grid, ready);
            filterLibrary(grid, index, empty);
        } else {
            preloadApps();
            waitForApps(grid, loading, index, empty);
        }

        View content = findViewById(android.R.id.content);
        libraryView = page;
        refreshLibrary = () -> {
            if (grid.getAdapter() == null || cachedApps == null) return; // ainda carregando
            int position = grid.getFirstVisiblePosition();
            bindLibrary(grid, cachedApps);
            filterLibrary(grid, index, empty); // mantém o texto pesquisado
            grid.setSelection(position);
        };
        setHomeContentVisible(false); // some já no início da transição
        page.setTranslationX(content.getWidth());
        applyInsets(page);
        addContentView(page, new ViewGroup.LayoutParams(-1, -1));
        page.requestApplyInsets();
        page.requestFocus();
        // Começa depois do primeiro layout, para a montagem não comer quadros da animação.
        page.post(() -> page.animate().translationX(0f).setDuration(240)
                .setInterpolator(new DecelerateInterpolator(1.5f)).start());
    }

    private void closeLibrary() {
        View page = libraryView;
        if (page == null || !libraryVisible) return;
        libraryVisible = false;
        hideKeyboard();
        setHomeContentVisible(true);
        page.animate().translationX(page.getWidth()).setDuration(190)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    if (libraryView != page) return;
                    if (!onHome || homeStale) { showHome(); return; }
                    removeLibrary();
                }).start();
    }

    // Esconde relógio e ícones (não o fundo) para não aparecerem através da biblioteca.
    private void setHomeContentVisible(boolean visible) {
        for (int i = 0; i < root.getChildCount(); i++)
            root.getChildAt(i).setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
    }

    private void removeLibrary() {
        if (libraryView == null) return;
        hideKeyboard();
        searchField = null;
        refreshLibrary = null;
        libraryView.animate().cancel();
        ((ViewGroup) libraryView.getParent()).removeView(libraryView);
        libraryView = null;
    }

    private void waitForApps(GridView grid, TextView loading, AlphabetIndexView index, TextView empty) {
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (!libraryVisible || grid.getParent() == null) return;
                List<ApplicationInfo> ready = cachedApps;
                if (ready != null) {
                    loading.setVisibility(View.GONE);
                    bindLibrary(grid, ready);
                    filterLibrary(grid, index, empty);
                } else {
                    handler.postDelayed(this, 80);
                }
            }
        }, 40);
    }

    private void bindLibrary(GridView grid, List<ApplicationInfo> apps) {
        LibraryAdapter adapter = new LibraryAdapter(apps);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, v, position, id) -> openFromLibrary(adapter.getItem(position).packageName));
        grid.setOnItemLongClickListener((parent, v, position, id) -> {
            showAppActions(adapter.getItem(position), true);
            return true;
        });
    }

    private static final class Holder {
        ImageView image;
        TextView name;
        CheckBox check;
        volatile String pkg;
    }

    private final class LibraryAdapter extends BaseAdapter {
        private final List<ApplicationInfo> all;
        private List<ApplicationInfo> apps;
        LibraryAdapter(List<ApplicationInfo> all) { this.all = all; this.apps = all; }
        void filter(String query) {
            String wanted = normalize(query);
            List<ApplicationInfo> found = new ArrayList<>();
            for (ApplicationInfo ai : all)
                if (normalize(labelCache.get(ai.packageName)).contains(wanted)) found.add(ai);
            apps = found;
            notifyDataSetChanged();
        }
        String letters() {
            StringBuilder out = new StringBuilder();
            for (ApplicationInfo ai : apps) out.append(initial(labelCache.get(ai.packageName)));
            return out.toString();
        }
        // Primeiro app da letra; se não houver, o da próxima letra disponível.
        int positionFor(char letter) {
            for (int l = AlphabetIndexView.LETTERS.indexOf(letter); l < AlphabetIndexView.LETTERS.length(); l++)
                for (int i = 0; i < apps.size(); i++)
                    if (initial(labelCache.get(apps.get(i).packageName)) == AlphabetIndexView.LETTERS.charAt(l)) return i;
            return Math.max(0, apps.size() - 1);
        }
        @Override public int getCount() { return apps.size(); }
        @Override public ApplicationInfo getItem(int position) { return apps.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View tile, ViewGroup parent) {
            Holder h;
            if (tile == null) {
                LinearLayout box = column(); box.setGravity(Gravity.CENTER); box.setPadding(dp(4), dp(6), dp(4), dp(6));
                box.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
                h = new Holder();
                h.image = new ImageView(MainActivity.this); h.image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                box.addView(h.image, new LinearLayout.LayoutParams(libraryIconSize(), libraryIconSize()));
                h.name = text("", 17, WHITE, true); styleName(h.name);
                LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2); np.topMargin = dp(4); box.addView(h.name, np);
                box.setTag(h);
                tile = box;
            } else h = (Holder) tile.getTag();

            ApplicationInfo ai = apps.get(position);
            h.name.setText(label(ai));
            bindIcon(h, ai);
            return tile;
        }
    }

    // Mostra o ícone do cache ou o carrega em segundo plano.
    private void bindIcon(Holder h, ApplicationInfo ai) {
        String pkg = ai.packageName;
        h.pkg = pkg;
        Bitmap icon = iconCache.get(pkg);
        h.image.setImageBitmap(icon);
        if (icon != null) return;
        appLoader.execute(() -> {
            if (!pkg.equals(h.pkg)) return; // o item já saiu da tela
            Bitmap loaded = loadIcon(ai);
            if (loaded != null) handler.post(() -> { if (pkg.equals(h.pkg)) h.image.setImageBitmap(loaded); });
        });
    }

    // Na tela de apps o índice ocupa uma faixa, então o ícone pode precisar ser menor.
    private int libraryIconSize() { return Math.min(iconSize(), maxIconSize()); }

    private EditText searchBar() {
        EditText field = new EditText(this);
        field.setHint("Pesquisar aplicativos");
        field.setTextColor(WHITE);
        field.setHintTextColor(0xFF9E9E9E);
        field.setTextSize(18);
        field.setSingleLine(true);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setBackground(bg(0xFF1B1B1B, 0xFF5A5A5A, 1, 26));
        field.setPadding(dp(20), 0, dp(20), 0);
        return field;
    }

    private void filterLibrary(GridView grid, AlphabetIndexView index, TextView empty) {
        LibraryAdapter adapter = (LibraryAdapter) grid.getAdapter();
        if (adapter == null || searchField == null) return;
        adapter.filter(searchField.getText().toString());
        grid.setSelection(0);
        index.setAvailable(adapter.letters());
        empty.setVisibility(adapter.getCount() == 0 ? View.VISIBLE : View.GONE);
    }

    private void openFromLibrary(String pkg) {
        hideKeyboard();
        launch(pkg);
        if (searchField != null) searchField.setText("");
    }

    private void hideKeyboard() {
        if (searchField == null || !searchField.hasFocus()) return;
        InputMethodManager keyboard = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        keyboard.hideSoftInputFromWindow(searchField.getWindowToken(), 0);
        searchField.clearFocus();
    }

    // No Android 15+ o conteúdo passa por trás das barras do sistema e do teclado.
    private void applyInsets(View page) {
        page.setOnApplyWindowInsetsListener((v, insets) -> {
            int left, top, right, bottom;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                left = i.left; top = i.top; right = i.right; bottom = i.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft(); top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight(); bottom = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(dp(14) + left, dp(12) + top, dp(14) + right, dp(12) + bottom);
            return insets;
        });
    }

    // Minúsculas e sem acentos, para "musica" encontrar "Música".
    private static String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }

    private static char initial(String label) {
        String n = normalize(label);
        char c = n.isEmpty() ? '#' : Character.toUpperCase(n.charAt(0));
        return c >= 'A' && c <= 'Z' ? c : '#';
    }

    // Guarda o ícone já no tamanho exibido.
    private Bitmap loadIcon(ApplicationInfo ai) {
        Bitmap cached = iconCache.get(ai.packageName);
        if (cached != null) return cached;
        try {
            Drawable d = getPackageManager().getApplicationIcon(ai);
            int size = iconSize();
            Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, size, size);
            d.draw(new Canvas(b));
            iconCache.put(ai.packageName, b);
            return b;
        } catch (Exception e) { return null; }
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_BACKGROUND) iconCache.evictAll();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) { longPressFired = false; sideSwipe = false; }
        // Depois de abrir as configurações, ignora o resto do mesmo toque.
        else if (longPressFired) return true;

        // Só na tela inicial.
        if (onHome && !libraryVisible) {
            if (action == MotionEvent.ACTION_DOWN) {
                globalDownX = event.getX(); globalDownY = event.getY();
                pressX = event.getX(); pressY = event.getY();
                handler.removeCallbacks(homeLongPress);
                if (!hitsLongClickable(root, event.getRawX(), event.getRawY()))
                    handler.postDelayed(homeLongPress, SETTINGS_PRESS_MS);
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (Math.abs(event.getX() - pressX) > dp(24) || Math.abs(event.getY() - pressY) > dp(24))
                    handler.removeCallbacks(homeLongPress);
                float dx = event.getX() - globalDownX, dy = event.getY() - globalDownY;
                // Puxada lateral, mesmo curta, não pode abrir o app que está sob o dedo.
                if (!sideSwipe && Math.abs(dx) > dp(16) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    sideSwipe = true;
                    handler.removeCallbacks(homeLongPress);
                    MotionEvent cancel = MotionEvent.obtain(event); cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel); cancel.recycle();
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                handler.removeCallbacks(homeLongPress);
            }
            if (sideSwipe) {
                // Abre só se o dedo percorreu, para a esquerda, a fração mínima da largura.
                if (action == MotionEvent.ACTION_UP && globalDownX - event.getX()
                        >= getWindow().getDecorView().getWidth() * LIBRARY_SWIPE) showLibrary();
                return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @Override public void onBackPressed() { if(libraryVisible)closeLibrary(); else if(guideView!=null)backFromGuide(); else if(pickingSlot)refreshEditHome(); else if(editing)showSettings(); else showHome(); }
}
