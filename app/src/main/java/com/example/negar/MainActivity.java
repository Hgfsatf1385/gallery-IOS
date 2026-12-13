package com.example.negar;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.icu.text.SimpleDateFormat;
import android.icu.util.ULocale;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.util.Size;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    static final int BLUE = 0xFF0A84FF;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 6)) {
        @Override
        protected int sizeOf(String key, Bitmap b) {
            return b.getByteCount();
        }
    };

    private List<Item> all = new ArrayList<>(), trash = new ArrayList<>(), every = new ArrayList<>(), faces = new ArrayList<>();
    private Map<String, List<Item>> places = new LinkedHashMap<>();
    private Editor editor;
    SharedPreferences prefs;
    private FrameLayout root;
    private Viewer viewer;
    private int tab = 0, mode = 2, columns; // mode: سال‌ها، ماه‌ها، همه
    private List<Item> opened; // آلبوم باز
    private String openedTitle;
    boolean inTrash, dark;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("negar", MODE_PRIVATE);
        columns = prefs.getInt("columns", 3);
        String[] need = Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION}
                : new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION};
        render();
        if (!allowed()) requestPermissions(need, 1);
    }

    private boolean granted(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean allowed() {
        if (Build.VERSION.SDK_INT < 33) return granted(Manifest.permission.READ_EXTERNAL_STORAGE);
        return granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_MEDIA_VIDEO)
                || (Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED));
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == 3) {
            if (result == RESULT_OK) open(hidden(), "پنهان‌شده");
            return;
        }
        if (result == RESULT_OK && viewer != null) closeViewer();
        load();
    }

    private void load() {
        if (!allowed()) {
            render();
            return;
        }
        pool.execute(() -> {
            List<Item> a = query(false), t = query(true);
            ui.post(() -> {
                boolean changed = !signature(a, t).equals(signature(every, trash));
                every = a;
                trash = t;
                if (changed) {
                    opened = null;
                    if (viewer == null && editor == null) render();
                    pool.execute(() -> {
                        List<Item> f = new ArrayList<>();
                        Map<String, List<Item>> p = new LinkedHashMap<>();
                        Scanner.scan(getContentResolver(), a, f, p);
                        ui.post(() -> {
                            faces = f;
                            places = p;
                            if (tab == 1 && opened == null && viewer == null && editor == null) render();
                        });
                    });
                }
            });
        });
    }

    private String signature(List<Item> a, List<Item> t) {
        long s = 0;
        for (Item i : a) s = s * 31 + i.id;
        return a.size() + ":" + t.size() + ":" + s;
    }

    private List<Item> query(boolean trashed) {
        Uri base = MediaStore.Files.getContentUri("external");
        Bundle args = new Bundle();
        args.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "media_type IN (1,3)");
        args.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, trashed ? MediaStore.MATCH_ONLY : MediaStore.MATCH_EXCLUDE);
        String[] cols = {"_id", "media_type", "date_added", "datetaken", "bucket_display_name",
                "_display_name", "_size", "width", "height", "duration"};
        List<Item> list = new ArrayList<>();
        try (Cursor c = getContentResolver().query(base, cols, args, null)) {
            while (c != null && c.moveToNext()) {
                Item i = new Item();
                i.id = c.getLong(0);
                i.video = c.getInt(1) == 3;
                long taken = c.getLong(3);
                i.date = taken > 0 ? taken : c.getLong(2) * 1000;
                i.album = c.getString(4) == null ? "سایر" : c.getString(4);
                i.name = c.getString(5) == null ? "" : c.getString(5);
                i.size = c.getLong(6);
                i.width = c.getInt(7);
                i.height = c.getInt(8);
                i.duration = c.getLong(9);
                i.uri = ContentUris.withAppendedId(i.video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, i.id);
                list.add(i);
            }
        }
        list.sort((x, y) -> Long.compare(x.date, y.date));
        return list;
    }

    // ---------- ظاهر ----------
    int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    static String date(long time, String pattern) {
        return new SimpleDateFormat(pattern, new ULocale("fa_IR@calendar=persian")).format(new Date(time));
    }

    int bg() { return dark ? Color.BLACK : Color.WHITE; }

    int fg() { return dark ? Color.WHITE : Color.BLACK; }

    GradientDrawable glass(int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                dark ? new int[]{0xE63A3A3C, 0xCC1C1C1E} : new int[]{0xF2FFFFFF, 0xCCF2F2F7});
        g.setCornerRadius(dp(radius));
        g.setStroke(dp(1), dark ? 0x55FFFFFF : 0x22000000);
        return g;
    }

    TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private TextView pill(LinearLayout row, String label, boolean on, Runnable action) {
        TextView t = text(label, 14, on ? BLUE : fg());
        t.setPadding(dp(16), dp(10), dp(16), dp(10));
        if (on) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(dark ? 0x33FFFFFF : 0x18000000);
            g.setCornerRadius(dp(30));
            t.setBackground(g);
        }
        t.setOnClickListener(v -> action.run());
        row.addView(t);
        return t;
    }

    private LinearLayout bar(int gravity, int bottom) {
        LinearLayout row = new LinearLayout(this);
        row.setBackground(glass(32));
        row.setElevation(dp(8));
        row.setPadding(dp(4), dp(4), dp(4), dp(4));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, gravity);
        lp.setMargins(dp(12), dp(12), dp(12), dp(bottom));
        root.addView(row, lp);
        return row;
    }

    private void render() {
        int theme = prefs.getInt("theme", 0);
        boolean system = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        dark = theme == 2 || (theme == 0 && system);
        getWindow().setStatusBarColor(bg());
        getWindow().setNavigationBarColor(bg());
        getWindow().getDecorView().setSystemUiVisibility(dark ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        root = new FrameLayout(this);
        root.setBackgroundColor(bg());
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        viewer = null;
        inTrash = false;
        Set<String> secret = prefs.getStringSet("hidden", new HashSet<>());
        all = new ArrayList<>();
        for (Item i : every) if (!secret.contains(String.valueOf(i.id))) all.add(i);

        if (!allowed()) {
            TextView t = text("برای نمایش عکس‌ها و ویدیوها دسترسی لازم است.\n\nباز کردن تنظیمات", 18, fg());
            t.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()))));
            root.addView(t);
            setContentView(root);
            return;
        }
        if (opened != null) {
            inTrash = opened == trash;
            showGrid(opened, openedTitle);
        } else if (tab == 1) showCollections();
        else if (tab == 2) showSearch();
        else if (mode == 2) showGrid(all, "کتابخانه");
        else showGroups(mode == 0 ? "yyyy" : "MMMM yyyy");

        if (tab == 0 && opened == null) {
            LinearLayout seg = bar(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 84);
            String[] names = {"سال‌ها", "ماه‌ها", "همه"};
            for (int i = 0; i < 3; i++) {
                final int n = i;
                pill(seg, names[i], mode == i, () -> { mode = n; render(); });
            }
        }
        LinearLayout tabs = bar(Gravity.BOTTOM | Gravity.START, 18);
        String[] names = {"کتابخانه", "مجموعه‌ها"};
        for (int i = 0; i < 2; i++) {
            final int n = i;
            pill(tabs, names[i], tab == i, () -> { tab = n; opened = null; render(); });
        }
        LinearLayout search = bar(Gravity.BOTTOM | Gravity.END, 18);
        pill(search, "🔍", tab == 2, () -> { tab = 2; opened = null; render(); });
        root.setAlpha(0.3f);
        root.animate().alpha(1).setDuration(220).start();
        setContentView(root);
    }

    // ---------- شبکه ----------
    private void thumb(ImageView view, Item item) {
        String key = item.uri.toString();
        view.setTag(key);
        Bitmap hit = cache.get(key);
        view.setImageBitmap(hit);
        if (hit != null) return;
        pool.execute(() -> {
            try {
                Bitmap b = getContentResolver().loadThumbnail(item.uri, new Size(360, 360), null);
                cache.put(key, b);
                ui.post(() -> {
                    if (key.equals(view.getTag())) {
                        view.setImageBitmap(b);
                        view.setAlpha(0f);
                        view.animate().alpha(1).setDuration(200).start();
                    }
                });
            } catch (Exception ignored) {
                // فایل خراب یا حذف‌شده: خانه خالی می‌ماند
            }
        });
    }

    private TextView header(String title, String sub) {
        TextView t = text(title + "\n" + sub, 24, fg());
        t.setGravity(Gravity.START);
        t.setPadding(dp(18), dp(14), dp(18), dp(10));
        return t;
    }

    private GridView grid(int cols, BaseAdapter adapter) {
        GridView g = new GridView(this);
        g.setNumColumns(cols);
        g.setHorizontalSpacing(dp(2));
        g.setVerticalSpacing(dp(2));
        g.setClipToPadding(false);
        g.setPadding(0, dp(84), 0, dp(150));
        g.setSelector(new ColorDrawable(Color.TRANSPARENT));
        g.setAdapter(adapter);
        root.addView(g);
        return g;
    }

    private abstract class Cells extends BaseAdapter {
        @Override
        public Object getItem(int p) { return p; }
        @Override
        public long getItemId(int p) { return p; }
    }

    private void showGrid(List<Item> items, String title) {
        HashSet<String> favorites = new HashSet<>(prefs.getStringSet("fav", new HashSet<>()));
        int cell = getResources().getDisplayMetrics().widthPixels / columns;
        GridView g = grid(columns, new Cells() {
            @Override
            public int getCount() { return items.size(); }

            @Override
            public View getView(int p, View old, ViewGroup parent) {
                FrameLayout f = (FrameLayout) old;
                if (f == null) {
                    f = new FrameLayout(MainActivity.this);
                    f.setLayoutParams(new AbsListView.LayoutParams(-1, cell));
                    ImageView image = new ImageView(MainActivity.this);
                    image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    f.addView(image);
                    TextView badge = text("", 12, Color.WHITE);
                    badge.setShadowLayer(6, 0, 0, Color.BLACK);
                    f.addView(badge, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
                }
                Item i = items.get(p);
                thumb((ImageView) f.getChildAt(0), i);
                String mark = favorites.contains(String.valueOf(i.id)) ? " ♥ " : "";
                if (i.video) mark += String.format(" %d:%02d ", i.duration / 60000, i.duration / 1000 % 60);
                ((TextView) f.getChildAt(1)).setText(mark);
                return f;
            }
        });
        g.setOnItemClickListener((a, v, p, id) -> {
            viewer = new Viewer(this, items, p);
            root.addView(viewer, new FrameLayout.LayoutParams(-1, -1));
            viewer.setElevation(dp(20));
        });
        // دو انگشت: تغییر اندازه‌ی شبکه
        ScaleGestureDetector pinch = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public void onScaleEnd(ScaleGestureDetector d) {
                int next = d.getScaleFactor() > 1 ? columns - 2 : columns + 2;
                float total = d.getCurrentSpan();
                if (total > 0 && next >= 1 && next <= 5) setColumns(next);
            }
        });
        g.setOnTouchListener((v, e) -> {
            pinch.onTouchEvent(e);
            return e.getPointerCount() > 1;
        });
        g.setSelection(items.size() - 1);
        TextView h = header(title, items.isEmpty() ? "موردی نیست" : items.size() + " مورد");
        h.setBackgroundColor(dark ? 0xCC000000 : 0xCCFFFFFF);
        root.addView(h, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        g.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView v, int s) { }

            public void onScroll(AbsListView v, int first, int visible, int count) {
                if (count > 0 && first < items.size()) {
                    h.setText(title + "\n" + date(items.get(first).date, "d MMMM yyyy") + " · " + count + " مورد");
                }
            }
        });
    }

    private void setColumns(int n) {
        columns = n;
        prefs.edit().putInt("columns", n).apply();
        render();
    }

    private void open(List<Item> items, String title) {
        opened = items;
        openedTitle = title;
        render();
    }

    /** کارت‌های دوستونه برای آلبوم‌ها، ماه‌ها و سال‌ها */
    private void cards(List<String> names, List<List<Item>> lists, String title) {
        int cell = getResources().getDisplayMetrics().widthPixels / 2;
        GridView g = grid(2, new Cells() {
            @Override
            public int getCount() { return names.size(); }

            @Override
            public View getView(int p, View old, ViewGroup parent) {
                FrameLayout f = new FrameLayout(MainActivity.this);
                f.setLayoutParams(new AbsListView.LayoutParams(-1, cell));
                f.setPadding(dp(7), dp(7), dp(7), dp(7));
                ImageView image = new ImageView(MainActivity.this);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                image.setBackground(glass(22));
                image.setClipToOutline(true);
                f.addView(image);
                List<Item> list = lists.get(p);
                if (!list.isEmpty()) thumb(image, list.get(list.size() - 1));
                TextView t = text(names.get(p) + "  " + list.size(), 15, Color.WHITE);
                t.setShadowLayer(8, 0, 0, Color.BLACK);
                t.setPadding(dp(12), 0, dp(12), dp(10));
                f.addView(t, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START));
                return f;
            }
        });
        g.setOnItemClickListener((a, v, p, id) -> {
            String n = names.get(p);
            if (n.startsWith("🔒")) unlock();
            else {
                open(lists.get(p), n);
                if (n.startsWith("✨") && !lists.get(p).isEmpty()) {
                    viewer = new Viewer(this, opened, 0);
                    viewer.setElevation(dp(20));
                    root.addView(viewer, new FrameLayout.LayoutParams(-1, -1));
                    viewer.play();
                }
            }
        });
        g.setOnItemLongClickListener((a, v, p, id) -> {
            prefs.edit().putString("pinned", names.get(p)).apply();
            render();
            return true;
        });
        TextView h = header(title, "");
        h.setBackgroundColor(bg());
        root.addView(h, new FrameLayout.LayoutParams(-1, dp(84), Gravity.TOP));
    }

    private void showGroups(String pattern) {
        Map<String, List<Item>> groups = new LinkedHashMap<>();
        for (Item i : all) groups.computeIfAbsent(date(i.date, pattern), k -> new ArrayList<>()).add(i);
        cards(new ArrayList<>(groups.keySet()), new ArrayList<>(groups.values()), "کتابخانه");
    }

    private void showCollections() {
        HashSet<String> fav = new HashSet<>(prefs.getStringSet("fav", new HashSet<>()));
        Map<String, List<Item>> groups = new LinkedHashMap<>();
        List<Item> favorites = new ArrayList<>(), videos = new ArrayList<>(), shots = new ArrayList<>(),
                recent = new ArrayList<>(all.subList(Math.max(0, all.size() - 60), all.size()));
        for (Item i : all) {
            if (fav.contains(String.valueOf(i.id))) favorites.add(i);
            if (i.video) videos.add(i);
            if (i.album.toLowerCase().contains("screenshot")) shots.add(i);
        }
        groups.put("موردعلاقه‌ها", favorites);
        groups.put("اخیر", recent);
        groups.put("ویدیوها", videos);
        groups.put("اسکرین‌شات‌ها", shots);
        groups.put("اخیراً حذف‌شده", trash);
        groups.put("👤 دارای چهره", faces);
        Map<String, List<Item>> months = new LinkedHashMap<>();
        for (Item i : all) months.computeIfAbsent(date(i.date, "MMMM yyyy"), k -> new ArrayList<>()).add(i);
        for (Map.Entry<String, List<Item>> m : months.entrySet()) {
            if (m.getValue().size() >= 5) groups.put("✨ خاطرات " + m.getKey(), m.getValue());
        }
        groups.putAll(places);
        groups.put("🔒 پنهان‌شده", new ArrayList<>());
        for (Item i : all) groups.computeIfAbsent("📁 " + i.album, k -> new ArrayList<>()).add(i);
        List<String> names = new ArrayList<>(groups.keySet());
        String pinned = prefs.getString("pinned", "");
        if (names.remove(pinned)) names.add(0, pinned);
        List<List<Item>> lists = new ArrayList<>();
        for (String n : names) lists.add(groups.get(n));
        cards(names, lists, "مجموعه‌ها");
        TextView gear = text("⚙", 24, BLUE);
        gear.setBackground(glass(30));
        gear.setElevation(dp(6));
        gear.setOnClickListener(v -> settings());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.TOP | Gravity.END);
        lp.setMargins(dp(14), dp(14), dp(14), 0);
        root.addView(gear, lp);
    }

    private void settings() {
        String[] items = {"ظاهر: مطابق گوشی", "ظاهر: روز", "ظاهر: شب", "شبکه: ۱ ستونه", "شبکه: ۳ ستونه", "شبکه: ۵ ستونه"};
        new AlertDialog.Builder(this, dark ? android.R.style.Theme_Material_Dialog_Alert
                : android.R.style.Theme_Material_Light_Dialog_Alert)
                .setTitle("تنظیمات")
                .setItems(items, (d, n) -> {
                    if (n < 3) {
                        prefs.edit().putInt("theme", n).apply();
                        render();
                    } else setColumns((n - 3) * 2 + 1);
                }).show();
    }

    private void showSearch() {
        LinearLayout box = new LinearLayout(this);
        EditText field = new EditText(this);
        field.setHint("نام فایل، آلبوم، ماه یا سال...");
        field.setTextColor(fg());
        field.setHintTextColor(Color.GRAY);
        field.setSingleLine();
        field.setBackground(glass(28));
        field.setPadding(dp(20), dp(14), dp(20), dp(14));
        box.addView(field, new LinearLayout.LayoutParams(-1, -2));
        box.setPadding(dp(14), dp(14), dp(14), dp(8));
        List<Item> found = new ArrayList<>(all);
        Cells adapter = new Cells() {
            @Override
            public int getCount() { return found.size(); }

            @Override
            public View getView(int p, View old, ViewGroup parent) {
                ImageView image = old == null ? new ImageView(MainActivity.this) : (ImageView) old;
                image.setLayoutParams(new AbsListView.LayoutParams(-1,
                        getResources().getDisplayMetrics().widthPixels / 3));
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumb(image, found.get(p));
                return image;
            }
        };
        GridView g = grid(3, adapter);
        g.setOnItemClickListener((a, v, p, id) -> {
            viewer = new Viewer(this, found, p);
            viewer.setElevation(dp(20));
            root.addView(viewer, new FrameLayout.LayoutParams(-1, -1));
        });
        root.addView(box, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable e) { }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
                String q = s.toString().trim().toLowerCase();
                found.clear();
                for (Item i : all) {
                    if ((i.name + " " + i.album + " " + date(i.date, "d MMMM yyyy")).toLowerCase().contains(q)) found.add(i);
                }
                adapter.notifyDataSetChanged();
            }
        });
    }

    // ---------- عملیات ----------
    private List<Item> hidden() {
        Set<String> secret = prefs.getStringSet("hidden", new HashSet<>());
        List<Item> list = new ArrayList<>();
        for (Item i : every) if (secret.contains(String.valueOf(i.id))) list.add(i);
        return list;
    }

    private void unlock() {
        KeyguardManager k = getSystemService(KeyguardManager.class);
        Intent ask = k.createConfirmDeviceCredentialIntent("پنهان‌شده", "قفل گوشی را وارد کن");
        if (ask == null) open(hidden(), "پنهان‌شده");
        else startActivityForResult(ask, 3);
    }

    void toggleHidden(Item item) {
        Set<String> secret = new HashSet<>(prefs.getStringSet("hidden", new HashSet<>()));
        String id = String.valueOf(item.id);
        if (!secret.remove(id)) secret.add(id);
        prefs.edit().putStringSet("hidden", secret).apply();
        opened = null;
        closeViewer();
    }

    void edit(Item item) {
        closeViewer();
        editor = new Editor(this, item.uri);
        editor.setElevation(dp(30));
        root.addView(editor, new FrameLayout.LayoutParams(-1, -1));
    }

    void closeEditor() {
        root.removeView(editor);
        editor = null;
        render();
        load();
    }

    void system(PendingIntent request) {
        try {
            startIntentSenderForResult(request.getIntentSender(), 2, null, 0, 0, 0);
        } catch (Exception e) {
            new AlertDialog.Builder(this).setMessage("انجام نشد").show();
        }
    }

    void closeViewer() {
        Viewer v = viewer;
        if (v == null) return;
        v.stop();
        root.removeView(v);
        viewer = null;
        render();
    }

    @Override
    public void onBackPressed() {
        if (editor != null) closeEditor();
        else if (viewer != null) closeViewer();
        else if (opened != null) {
            opened = null;
            render();
        } else super.onBackPressed();
    }
}
