package pl.afewmoresteps.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.ArrayAdapter;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Native visual editor ported from the BrawlDaily Android editor pattern.
 * Documents are stored per app screen and rendered by MainActivity for all users.
 */
public final class NativeVisualEditor {
    public static final int REQUEST_IMAGE = 9314;

    // Match BrawlDaily's native editor palette while keeping the Krokomierz content theme independent.
    private static final int BG = Color.rgb(11, 8, 19);
    private static final int SURFACE = Color.rgb(24, 19, 34);
    private static final int SURFACE_ALT = Color.rgb(34, 27, 46);
    private static final int WHITE = Color.rgb(249, 246, 255);
    private static final int MUTED = Color.rgb(174, 166, 190);
    private static final int ACCENT = Color.rgb(255, 200, 61);
    private static final String[] PATHS = {
            "/native-home", "/native-stats", "/native-map", "/native-diary", "/native-more"
    };
    private static final String[] LABELS = {
            "Ekran główny", "Statystyki", "Mapa", "Dziennik", "Więcej"
    };
    private static final java.util.Set<String> ACTIONS = new java.util.HashSet<>(
            java.util.Arrays.asList("open", "close", "toggle"));
    private static final java.util.Set<String> OPEN = new java.util.HashSet<>(
            java.util.Arrays.asList("fade", "slide-up", "zoom", "none"));
    private static final java.util.Set<String> CLICK = new java.util.HashSet<>(
            java.util.Arrays.asList("press", "pulse", "none"));

    private final Activity activity;
    private final String token;
    private final Consumer<Boolean> exitCallback;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> undo = new ArrayDeque<>();
    private final ArrayDeque<String> redo = new ArrayDeque<>();
    private final Map<String, View> canvasViews = new HashMap<>();

    private String path = "/native-home";
    private JSONObject elements = new JSONObject();
    private String savedJson = "{}";
    private String selectedId;
    private String note = "Dwuklik / stuknięcie zaznacza element. 🔑 uruchamia jego funkcję.";
    private boolean saving;
    private boolean closed;
    private FrameLayout canvas;
    private LinearLayout editorBody;
    private TextView status;
    private EditText imageTarget;
    private final Runnable autoSave = () -> save(false);

    public NativeVisualEditor(Activity activity, String token, Consumer<Boolean> exitCallback) {
        this.activity = activity;
        this.token = token == null ? "" : token;
        this.exitCallback = exitCallback;
    }

    public void open() {
        renderShell();
        load(path);
    }

    public boolean onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_IMAGE) return false;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            note = "Nie wybrano grafiki.";
            render();
            return true;
        }
        applyImage(data.getData());
        return true;
    }

    public void onBackPressed() {
        if (saving) {
            toast("Zapis trwa. Poczekaj na jego zakończenie.");
            return;
        }
        if (hasChanges()) {
            new AlertDialog.Builder(activity)
                    .setTitle("Niezapisane zmiany")
                    .setMessage("Czy zapisać zmiany przed zamknięciem edytora?")
                    .setNegativeButton("Odrzuć", (d, w) -> exitCallback.accept(false))
                    .setNeutralButton("Wróć", null)
                    .setPositiveButton("Zapisz", (d, w) -> save(true))
                    .show();
        } else exitCallback.accept(false);
    }

    public void destroy() {
        closed = true;
        handler.removeCallbacks(autoSave);
        io.shutdown();
    }

    private void renderShell() {
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        editorBody = new LinearLayout(activity);
        editorBody.setOrientation(LinearLayout.VERTICAL);
        editorBody.setPadding(dp(14), dp(12), dp(14), dp(24));
        scroll.addView(editorBody, new ScrollView.LayoutParams(-1, -2));
        activity.setContentView(scroll);
    }

    private void load(String target) {
        if (saving) { toast("Trwa zapisywanie edytora."); return; }
        path = target;
        selectedId = null;
        note = "Wczytywanie sekcji…";
        render();
        io.execute(() -> {
            try {
                JSONObject response = NativeApi.requestAt(NativeApi.UI_EDITOR_URL,
                        "/v1/ui-editor?path=" + Uri.encode(path), "GET", null, token);
                JSONObject document = response.optJSONObject("document");
                JSONObject loaded = document == null ? null : document.optJSONObject("elements");
                JSONObject next = loaded == null ? new JSONObject() : loaded;
                seedTargetElements(next, path);
                activity.runOnUiThread(() -> {
                    if (closed) return;
                    elements = next;
                    savedJson = elements.toString();
                    undo.clear();
                    redo.clear();
                    note = "Sekcja gotowa. Zmiany zapisuj przyciskiem Zapisz.";
                    render();
                });
            } catch (Exception error) {
                activity.runOnUiThread(() -> {
                    if (closed) return;
                    note = "Nie udało się wczytać edytora: " + safeMessage(error);
                    render();
                });
            }
        });
    }

    private void seedTargetElements(JSONObject target, String page) {
        String[] ids;
        if ("/native-home".equals(page)) {
            ids = new String[]{"home.title","home.subtitle","home.logo","home.heroCard","home.heroLabel","home.steps","home.stepsLabel","home.sensorStatus",
                    "home.distance","home.distance.label","home.distance.card","home.calories","home.calories.label","home.calories.card",
                    "home.minutes","home.minutes.label","home.minutes.card","home.totalCard","home.total","home.totalLabel","home.totalDescription",
                    "home.recordCard","home.record","home.recordLabel","home.recordDescription","home.quickCard","home.quickTitle","home.quickDescription",
                    "home.statsButton","home.mapButton","home.citiesCard"};
        } else if ("/native-stats".equals(page)) {
            ids = new String[]{"stats.title","stats.subtitle","stats.logo","stats.summaryCard","stats.summary","stats.today","stats.week","stats.month","stats.total","stats.record","stats.chartCard","stats.chartTitle","stats.chartDescription","stats.historyCard","stats.historyTitle","stats.historyDescription"};
        } else if ("/native-map".equals(page)) {
            ids = new String[]{"map.title","map.subtitle","map.logo","map.routeCard","map.routeTitle","map.routeButton","map.routeStatus","map.mapCard","map.mapTitle","map.locateButton","map.mapHint","map.citiesCard","map.citiesTitle","map.citiesDescription","map.addCityButton","map.placesCard","map.placesTitle","map.routesCard","map.routesTitle"};
        } else if ("/native-diary".equals(page)) {
            ids = new String[]{"diary.title","diary.subtitle","diary.logo","diary.formCard","diary.formTitle","diary.saveButton","diary.entriesCard","diary.entriesTitle"};
        } else {
            ids = new String[]{"more.title","more.subtitle","more.logo","more.accountCard","more.accountTitle","more.accountEmail","more.accountRole",
                    "more.settingsCard","more.settings","more.settingsDescription","more.strideLabel","more.weightLabel","more.lowPowerSwitch",
                    "more.notificationsSwitch","more.saveSettingsButton","more.awardsCard","more.achievements","more.logout",
                    "more.adminCard","more.adminTitle","more.adminDescription","more.createTripButton","more.openEditorButton","more.resetButton"};
        }
        for (String id : ids) {
            if (target.has("target:" + id)) continue;
            try {
                JSONObject item = new JSONObject();
                item.put("text", "");
                item.put("style", new JSONObject());
                target.put("target:" + id, item);
            } catch (JSONException ignored) { }
        }
    }

    private void render() {
        if (editorBody == null || closed) return;
        editorBody.removeAllViews();
        addText(editorBody, "EDYTOR WYGLĄDU APLIKACJI", 11, ACCENT, true);
        addText(editorBody, "Edytuj elementy prawdziwych ekranów, dodawaj własne grafiki i komponenty.", 13, MUTED, false);
        addGap(editorBody, 10);

        LinearLayout top = row();
        Spinner pages = new Spinner(activity);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, LABELS);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        pages.setAdapter(adapter);
        int selected = 0;
        for (int i = 0; i < PATHS.length; i++) if (PATHS[i].equals(path)) selected = i;
        pages.setSelection(selected, false);
        top.addView(pages, new LinearLayout.LayoutParams(0, dp(48), 1));
        top.addView(button("Wczytaj", false, () -> {
            int index = pages.getSelectedItemPosition();
            if (index >= 0 && index < PATHS.length) requestPage(PATHS[index]);
        }), new LinearLayout.LayoutParams(dp(96), dp(48)));
        editorBody.addView(top);
        addGap(editorBody, 8);

        HorizontalScrollView toolsScroll = new HorizontalScrollView(activity);
        toolsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tools = row();
        tools.addView(button("+ Tekst", false, () -> add("text")), new LinearLayout.LayoutParams(dp(100), dp(44)));
        tools.addView(button("+ Przycisk", false, () -> add("button")), new LinearLayout.LayoutParams(dp(112), dp(44)));
        tools.addView(button("+ Panel", false, () -> add("panel")), new LinearLayout.LayoutParams(dp(100), dp(44)));
        tools.addView(button("+ Kształt", false, () -> add("shape")), new LinearLayout.LayoutParams(dp(104), dp(44)));
        tools.addView(button("+ Obraz", false, () -> add("image")), new LinearLayout.LayoutParams(dp(100), dp(44)));
        toolsScroll.addView(tools);
        editorBody.addView(toolsScroll);
        addGap(editorBody, 10);

        TextView canvasTitle = text("PODGLĄD I ZAZNACZANIE", 11, ACCENT, true);
        editorBody.addView(canvasTitle);
        canvas = new FrameLayout(activity);
        canvas.setBackground(round(SURFACE_ALT, 18, Color.rgb(62, 92, 102)));
        int maxHeight = 440;
        JSONArray names = elements.names();
        if (names != null) {
            for (int i = 0; i < names.length(); i++) {
                String id = names.optString(i);
                JSONObject item = elements.optJSONObject(id);
                if (item == null || item.optBoolean("deleted")) continue;
                JSONObject created = item.optJSONObject("created");
                if (created != null) {
                    maxHeight = Math.max(maxHeight, Math.min(1400, created.optInt("y", 24) + created.optInt("height", 72) + 32));
                    View view = createElement(id, item, true);
                    if (view == null) continue;
                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                            dp(clamp(created.optInt("width", 220), 24, 1000)),
                            dp(clamp(created.optInt("height", 72), 24, 1000)),
                            Gravity.TOP | Gravity.LEFT);
                    lp.leftMargin = dp(clamp(created.optInt("x", 24), 0, 1000));
                    lp.topMargin = dp(clamp(created.optInt("y", 24), 0, 1400));
                    canvas.addView(view, lp);
                    applyPreviewStyle(view, item);
                    canvasViews.put(id, view);
                    attachDrag(view, id, true);
                } else if (id.startsWith("target:")) {
                    View target = createTargetPreview(id, item);
                    if (target == null) continue;
                    JSONObject targetStyle = item.optJSONObject("style");
                    int targetHeight = targetStyle == null ? 42 : parseDimension(targetStyle.optString("height", "42"), 42);
                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, dp(clamp(targetHeight, 24, 800)), Gravity.TOP);
                    lp.leftMargin = dp(8);
                    lp.rightMargin = dp(8);
                    lp.topMargin = dp(8 + i * 46);
                    target.setTag(id);
                    canvas.addView(target, lp);
                    applyPreviewStyle(target, item);
                    canvasViews.put(id, target);
                    attachTargetDrag(target, id);
                }
            }
        }
        editorBody.addView(canvas, new LinearLayout.LayoutParams(-1, dp(maxHeight)));
        addGap(editorBody, 10);

        LinearLayout history = row();
        history.addView(button("↶ Cofnij", false, this::undo), new LinearLayout.LayoutParams(0, dp(44), 1));
        history.addView(button("↷ Ponów", false, this::redo), new LinearLayout.LayoutParams(0, dp(44), 1));
        history.addView(button("🔑 Uruchom", false, this::unlockSelected), new LinearLayout.LayoutParams(0, dp(44), 1));
        editorBody.addView(history);
        addGap(editorBody, 10);

        renderLayers();
        renderProperties();

        LinearLayout saveRow = row();
        saveRow.addView(button("Zapisz wszystkie zmiany", true, () -> save(false)),
                new LinearLayout.LayoutParams(0, dp(50), 1));
        saveRow.addView(button("Zamknij", false, this::onBackPressed),
                new LinearLayout.LayoutParams(dp(100), dp(50)));
        editorBody.addView(saveRow);
        status = text(note, 11, MUTED, false);
        status.setPadding(0, dp(10), 0, 0);
        editorBody.addView(status);
    }

    private void requestPage(String next) {
        if (!hasChanges()) { load(next); return; }
        new AlertDialog.Builder(activity).setTitle("Niezapisane zmiany")
                .setMessage("Zapisać aktualną sekcję przed przejściem dalej?")
                .setNegativeButton("Odrzuć", (d, w) -> load(next))
                .setNeutralButton("Anuluj", null)
                .setPositiveButton("Zapisz", (d, w) -> savePageThen(next)).show();
    }

    private void savePageThen(String next) {
        save(true, () -> load(next));
    }

    private View createTargetPreview(String id, JSONObject item) {
        String label = id.substring("target:".length());
        if (label.endsWith(".logo")) {
            ImageView image = new ImageView(activity);
            Bitmap bitmap = decodeImage(item.optString("image", ""));
            if (bitmap != null) image.setImageBitmap(bitmap);
            else image.setImageResource(R.drawable.app_logo);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setBackground(round(SURFACE, 10, selectedId != null && selectedId.equals(id) ? ACCENT : Color.rgb(63, 86, 97)));
            image.setAlpha(item.optBoolean("hidden") ? 0.35f : 1f);
            return image;
        }
        TextView view = text(item.optString("text", "").trim().isEmpty() ? "✦ " + label : item.optString("text"), 13,
                WHITE, true);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(dp(12), dp(6), dp(12), dp(6));
        view.setBackground(round(SURFACE, 12, selectedId != null && selectedId.equals(id) ? ACCENT : Color.rgb(63, 86, 97)));
        view.setAlpha(item.optBoolean("hidden") ? 0.35f : 1f);
        return view;
    }

    private View createElement(String id, JSONObject item, boolean editorMode) {
        JSONObject c = item.optJSONObject("created");
        if (c == null) return null;
        String type = c.optString("type", "text");
        JSONObject style = item.optJSONObject("style");
        int foreground = parseColor(style == null ? null : style.optString("color", null), WHITE);
        int background = parseColor(style == null ? null : style.optString("backgroundColor", null),
                "button".equals(type) ? ACCENT : SURFACE);
        int stroke = selectedId != null && selectedId.equals(id) ? ACCENT : Color.TRANSPARENT;
        if ("image".equals(type)) {
            ImageView image = new ImageView(activity);
            image.setScaleType(imageScale(style == null ? "centerCrop" : style.optString("objectFit", "cover")));
            Bitmap bitmap = decodeImage(c.optString("image", item.optString("image", "")));
            if (bitmap != null) image.setImageBitmap(bitmap);
            image.setBackground(round(SURFACE, 12, stroke));
            image.setContentDescription("Grafika w edytorze");
            return image;
        }
        if ("shape".equals(type)) {
            View shape = new View(activity);
            shape.setBackground(round(background, parseRadius(style), stroke));
            return shape;
        }
        String value = c.optString("text", "");
        if (value.isEmpty()) value = "button".equals(type) ? "Nowy przycisk" : "panel".equals(type) ? "Nowy panel" : "Nowy tekst";
        TextView view = text(value, parseSize(style), foreground, true);
        view.setPadding(dp(10), dp(6), dp(10), dp(6));
        view.setGravity("button".equals(type) ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
        view.setBackground(round(background, parseRadius(style), stroke));
        if ("panel".equals(type)) view.setGravity(Gravity.TOP | Gravity.LEFT);
        return view;
    }

    private void applyPreviewStyle(View view, JSONObject item) {
        try {
            JSONObject previewConfig = new JSONObject(item.toString());
            previewConfig.remove("hidden");
            applyView(view, previewConfig, activity);
            float opacity = parseOpacity(item.optJSONObject("style"));
            view.setAlpha(item.optBoolean("hidden") ? opacity * 0.35f : opacity);
        } catch (Exception ignored) { }
    }

    private void attachTargetDrag(View view, String id) {
        view.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY, startTranslationX, startTranslationY;
            boolean moved;
            @Override public boolean onTouch(View target, MotionEvent event) {
                if (event.getAction() == MotionEvent.ACTION_DOWN) {
                    selectedId = id;
                    downX = event.getRawX();
                    downY = event.getRawY();
                    startTranslationX = target.getTranslationX();
                    startTranslationY = target.getTranslationY();
                    moved = false;
                    return true;
                }
                if (event.getAction() == MotionEvent.ACTION_MOVE) {
                    float dx = event.getRawX() - downX;
                    float dy = event.getRawY() - downY;
                    if (Math.abs(dx) + Math.abs(dy) > dp(4)) moved = true;
                    target.setTranslationX(startTranslationX + dx);
                    target.setTranslationY(startTranslationY + dy);
                    return true;
                }
                if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) {
                    if (moved) {
                        remember();
                        JSONObject item = elements.optJSONObject(id);
                        if (item != null) {
                            try {
                                JSONObject style = item.optJSONObject("style");
                                if (style == null) style = new JSONObject();
                                int x = Math.round(target.getTranslationX() / getDensity());
                                int y = Math.round(target.getTranslationY() / getDensity());
                                style.put("translate", x + "," + y);
                                item.put("style", style);
                            } catch (JSONException ignored) { }
                        }
                    } else {
                        selectedId = id;
                    }
                    render();
                    return true;
                }
                return true;
            }
        });
    }

    private void attachDrag(View view, String id, boolean draggable) {
        view.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int left, top;
            boolean moved;
            @Override public boolean onTouch(View v, MotionEvent event) {
                if (!draggable) {
                    if (event.getAction() == MotionEvent.ACTION_UP) { selectedId = id; render(); }
                    return true;
                }
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
                if (event.getAction() == MotionEvent.ACTION_DOWN) {
                    selectedId = id; downX = event.getRawX(); downY = event.getRawY();
                    left = lp.leftMargin; top = lp.topMargin; moved = false; return true;
                }
                if (event.getAction() == MotionEvent.ACTION_MOVE) {
                    int dx = Math.round(event.getRawX() - downX);
                    int dy = Math.round(event.getRawY() - downY);
                    if (Math.abs(dx) + Math.abs(dy) > dp(4)) moved = true;
                    lp.leftMargin = Math.max(0, Math.min(canvas.getWidth() - v.getWidth(), left + dx));
                    lp.topMargin = Math.max(0, Math.min(dp(1400), top + dy));
                    canvas.updateViewLayout(v, lp);
                    return true;
                }
                if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) {
                    if (moved) {
                        remember();
                        JSONObject item = elements.optJSONObject(id);
                        JSONObject created = item == null ? null : item.optJSONObject("created");
                        if (created != null) {
                            try {
                                created.put("x", Math.max(0, Math.round(lp.leftMargin / getDensity())));
                                created.put("y", Math.max(0, Math.round(lp.topMargin / getDensity())));
                            } catch (JSONException ignored) { }
                        }
                    }
                    render();
                    return true;
                }
                return true;
            }
        });
    }

    private void renderLayers() {
        addText(editorBody, "WARSTWY I ELEMENTY", 11, ACCENT, true);
        JSONArray names = elements.names();
        if (names == null || names.length() == 0) {
            addText(editorBody, "Brak elementów. Użyj przycisków dodawania.", 12, MUTED, false);
            return;
        }
        for (int i = 0; i < names.length(); i++) {
            String id = names.optString(i);
            JSONObject item = elements.optJSONObject(id);
            if (item == null || item.optBoolean("deleted")) continue;
            JSONObject c = item.optJSONObject("created");
            String title = c == null ? "Element aplikacji · " + id.substring(Math.min(7, id.length()))
                    : c.optString("type", "element") + " · " + c.optString("text", id);
            if (title.length() > 54) title = title.substring(0, 54) + "…";
            editorBody.addView(button((id.equals(selectedId) ? "✓ " : "") + title, false, () -> { selectedId = id; render(); }));
        }
        addGap(editorBody, 10);
    }

    private void renderProperties() {
        addText(editorBody, "WŁAŚCIWOŚCI", 11, ACCENT, true);
        if (selectedId == null) {
            addText(editorBody, "Zaznacz element na planszy lub wybierz go z listy warstw.", 12, MUTED, false);
            addGap(editorBody, 10);
            return;
        }
        JSONObject item = elements.optJSONObject(selectedId);
        if (item == null) return;
        JSONObject created = item.optJSONObject("created");
        boolean target = created == null;
        String originalText = target ? item.optString("text", "") : created.optString("text", "");
        boolean dynamicTarget = selectedId.matches("target:(home|stats)\\.(steps|distance|calories|minutes|total|record|today|week|month)");
        EditText elementText = input(dynamicTarget ? "Format tekstu, np. {value} kroków" : "Tekst elementu",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        elementText.setSingleLine(false); elementText.setMinLines(2); elementText.setText(originalText);
        editorBody.addView(elementText);
        CheckBox hidden = new CheckBox(activity);
        hidden.setText("Ukryj element");
        hidden.setTextColor(WHITE);
        hidden.setChecked(item.optBoolean("hidden"));
        editorBody.addView(hidden);

        EditText href = input("Adres / ścieżka po kliknięciu", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        href.setText(target ? item.optString("href", "") : created.optString("href", ""));
        editorBody.addView(href);
        EditText background = input("#16303C", InputType.TYPE_CLASS_TEXT);
        EditText color = input("#FFFFFF", InputType.TYPE_CLASS_TEXT);
        EditText border = input("#45DCC0", InputType.TYPE_CLASS_TEXT);
        EditText radius = input("16", InputType.TYPE_CLASS_NUMBER);
        EditText fontSize = input("16", InputType.TYPE_CLASS_NUMBER);
        EditText position = input("X,Y dp", InputType.TYPE_CLASS_TEXT);
        EditText size = input("Szerokość,Wysokość dp", InputType.TYPE_CLASS_TEXT);
        EditText rotation = input("Obrót w stopniach", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        EditText scale = input("Skala 0,25–3,0", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        EditText opacity = input("Przezroczystość 0–1", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        JSONObject style = item.optJSONObject("style");
        background.setText(style == null ? "#16303C" : style.optString("backgroundColor", "#16303C"));
        color.setText(style == null ? "#FFFFFF" : style.optString("color", "#FFFFFF"));
        border.setText(style == null ? "#45DCC0" : style.optString("borderColor", "#45DCC0"));
        radius.setText(style == null ? "16" : style.optString("borderRadius", "16").replace("dp", "").replace("px", ""));
        fontSize.setText(style == null ? "16" : style.optString("fontSize", "16").replace("sp", "").replace("px", ""));
        if (created != null) {
            position.setText(created.optInt("x", 24) + "," + created.optInt("y", 24));
            size.setText(created.optInt("width", 220) + "," + created.optInt("height", 72));
        } else if (style != null) {
            position.setText(style.optString("translate", "0,0"));
            if (style.has("width") || style.has("height")) {
                size.setText(style.optString("width", "") + "," + style.optString("height", ""));
            }
        }
        rotation.setText(style == null ? "0" : style.optString("rotate", "0"));
        scale.setText(style == null ? "1" : style.optString("scale", "1"));
        opacity.setText(style == null ? "1" : style.optString("opacity", "1"));
        editorBody.addView(fieldLabel("Kolor tła", background));
        editorBody.addView(fieldLabel("Kolor tekstu", color));
        editorBody.addView(fieldLabel("Kolor obramowania", border));
        editorBody.addView(fieldLabel("Promień zaokrąglenia", radius));
        editorBody.addView(fieldLabel("Rozmiar tekstu", fontSize));
        editorBody.addView(fieldLabel("Pozycja / przesunięcie X,Y dp", position));
        editorBody.addView(fieldLabel("Rozmiar szerokość,wysokość dp (puste = auto)", size));
        editorBody.addView(fieldLabel("Obrót °", rotation));
        editorBody.addView(fieldLabel("Skala", scale));
        editorBody.addView(fieldLabel("Przezroczystość 0–1", opacity));
        EditText action = input("none / open / close / toggle", InputType.TYPE_CLASS_TEXT);
        action.setText(item.optString("action", "none"));
        EditText targetId = input("ID elementu docelowego", InputType.TYPE_CLASS_TEXT);
        targetId.setText(item.optString("targetId", ""));
        EditText openAnimation = input("fade / slide-up / zoom / none", InputType.TYPE_CLASS_TEXT);
        openAnimation.setText(item.optString("openAnimation", "fade"));
        EditText clickAnimation = input("press / pulse / none", InputType.TYPE_CLASS_TEXT);
        clickAnimation.setText(item.optString("clickAnimation", "press"));
        editorBody.addView(fieldLabel("Akcja przy kliknięciu", action));
        editorBody.addView(fieldLabel("Element docelowy akcji", targetId));
        editorBody.addView(button("Wybierz element z listy", false, () -> {
            ArrayList<String> ids = new ArrayList<>();
            ArrayList<String> labels = new ArrayList<>();
            JSONArray candidates = elements.names();
            if (candidates != null) {
                for (int i = 0; i < candidates.length(); i++) {
                    String candidateId = candidates.optString(i);
                    if (candidateId.equals(selectedId)) continue;
                    JSONObject candidate = elements.optJSONObject(candidateId);
                    if (candidate == null || candidate.optBoolean("deleted")) continue;
                    JSONObject candidateCreated = candidate.optJSONObject("created");
                    if (candidateCreated == null && !candidateId.startsWith("target:")) continue;
                    String summary = candidateCreated == null
                            ? candidateId.substring(Math.min(7, candidateId.length()))
                            : candidateCreated.optString("text", candidateId);
                    if (summary.length() > 32) summary = summary.substring(0, 32) + "…";
                    ids.add(candidateId);
                    labels.add(summary + "  [" + candidateId + "]");
                }
            }
            if (ids.isEmpty()) { toast("Dodaj lub wybierz element docelowy."); return; }
            new AlertDialog.Builder(activity).setTitle("Wybierz element docelowy")
                    .setItems(labels.toArray(new String[0]), (dialog, which) -> targetId.setText(ids.get(which)))
                    .setNegativeButton("Anuluj", null).show();
        }));
        editorBody.addView(fieldLabel("Animacja otwarcia", openAnimation));
        editorBody.addView(fieldLabel("Animacja kliknięcia", clickAnimation));

        CheckBox countdownEnabled = new CheckBox(activity);
        countdownEnabled.setText("Element wyświetla odliczanie");
        countdownEnabled.setTextColor(WHITE);
        countdownEnabled.setChecked(item.optBoolean("countdown"));
        EditText countdownEnd = input("2027-01-01T22:00:00Z", InputType.TYPE_CLASS_TEXT);
        countdownEnd.setText(item.optString("countdownEnd", ""));
        editorBody.addView(countdownEnabled);
        editorBody.addView(fieldLabel("Data końcowa ISO 8601", countdownEnd));
        if ((created != null && "image".equals(created.optString("type"))) ||
                (target && selectedId.endsWith(".logo"))) {
            editorBody.addView(button("🖼 Wybierz / podmień grafikę", false, this::chooseImage));
        }
        editorBody.addView(button("Zastosuj właściwości", true, () -> {
            try {
                remember();
                if (target) item.put("text", elementText.getText().toString());
                else created.put("text", elementText.getText().toString());
                item.put("hidden", hidden.isChecked());
                String destination = cleanHrefLocal(href.getText().toString());
                if (target) item.put("href", destination); else created.put("href", destination);
                String actionValue = action.getText().toString().trim().toLowerCase(Locale.ROOT);
                if (!"none".equals(actionValue) && !ACTIONS.contains(actionValue)) throw new IllegalArgumentException("Nieprawidłowa akcja.");
                String targetValue = targetId.getText().toString().trim();
                if (!"none".equals(actionValue) && (targetValue.isEmpty() || targetValue.equals(selectedId) || !elements.has(targetValue)))
                    throw new IllegalArgumentException("Wybierz istniejący element docelowy.");
                if ("none".equals(actionValue)) { item.remove("action"); item.remove("targetId"); }
                else { item.put("action", actionValue); item.put("targetId", targetValue); }
                String open = openAnimation.getText().toString().trim();
                String click = clickAnimation.getText().toString().trim();
                if (!OPEN.contains(open) || !CLICK.contains(click)) throw new IllegalArgumentException("Nieprawidłowa animacja.");
                item.put("openAnimation", open); item.put("clickAnimation", click);
                boolean countdown = countdownEnabled.isChecked();
                item.put("countdown", countdown);
                if (countdown) {
                    String endValue = countdownEnd.getText().toString().trim();
                    Instant endInstant = Instant.parse(endValue);
                    if (endInstant.toEpochMilli() <= System.currentTimeMillis()) {
                        throw new IllegalArgumentException("Data końcowa odliczania musi być w przyszłości.");
                    }
                    item.put("countdownEnd", endInstant.toString());
                } else {
                    item.remove("countdownEnd");
                }
                JSONObject nextStyle = item.optJSONObject("style");
                if (nextStyle == null) nextStyle = new JSONObject();
                int bgColor = Color.parseColor(background.getText().toString().trim());
                int fgColor = Color.parseColor(color.getText().toString().trim());
                int borderColor = Color.parseColor(border.getText().toString().trim());
                nextStyle.put("backgroundColor", String.format(Locale.US, "#%06X", 0xFFFFFF & bgColor));
                nextStyle.put("color", String.format(Locale.US, "#%06X", 0xFFFFFF & fgColor));
                nextStyle.put("borderColor", String.format(Locale.US, "#%06X", 0xFFFFFF & borderColor));
                nextStyle.put("borderRadius", clamp(Integer.parseInt(radius.getText().toString().trim()), 0, 64) + "px");
                nextStyle.put("fontSize", clamp(Integer.parseInt(fontSize.getText().toString().trim()), 8, 64) + "sp");
                float rotationValue = Float.parseFloat(rotation.getText().toString().trim().replace(',', '.'));
                float scaleValue = Float.parseFloat(scale.getText().toString().trim().replace(',', '.'));
                float opacityValue = Float.parseFloat(opacity.getText().toString().trim().replace(',', '.'));
                if (rotationValue < -360f || rotationValue > 360f) throw new IllegalArgumentException("Obrót musi mieścić się od -360 do 360 stopni.");
                if (scaleValue < 0.25f || scaleValue > 3f) throw new IllegalArgumentException("Skala musi mieścić się od 0,25 do 3.");
                if (opacityValue < 0f || opacityValue > 1f) throw new IllegalArgumentException("Przezroczystość musi mieścić się od 0 do 1.");
                nextStyle.put("rotate", String.valueOf(rotationValue));
                nextStyle.put("scale", String.valueOf(scaleValue));
                nextStyle.put("opacity", String.valueOf(opacityValue));
                item.put("style", nextStyle);
                String[] xy = position.getText().toString().split(",");
                if (xy.length != 2) throw new IllegalArgumentException("Pozycja musi zawierać dwie liczby X,Y.");
                int positionX = clamp(Integer.parseInt(xy[0].trim()), -1000, 1000);
                int positionY = clamp(Integer.parseInt(xy[1].trim()), -1000, 1800);
                if (created != null) {
                    String[] wh = size.getText().toString().split(",");
                    if (wh.length != 2) throw new IllegalArgumentException("Rozmiar musi zawierać dwie liczby.");
                    created.put("x", Math.max(0, positionX));
                    created.put("y", Math.max(0, positionY));
                    created.put("width", clamp(Integer.parseInt(wh[0].trim()), 24, 1000));
                    created.put("height", clamp(Integer.parseInt(wh[1].trim()), 24, 1000));
                } else {
                    nextStyle.put("translate", positionX + "," + positionY);
                    String rawSize = size.getText().toString().trim();
                    if (rawSize.isEmpty()) {
                        nextStyle.remove("width");
                        nextStyle.remove("height");
                    } else {
                        String[] wh = rawSize.split(",");
                        if (wh.length != 2) throw new IllegalArgumentException("Rozmiar musi zawierać dwie liczby.");
                        nextStyle.put("width", clamp(Integer.parseInt(wh[0].trim()), 24, 1000));
                        nextStyle.put("height", clamp(Integer.parseInt(wh[1].trim()), 24, 1000));
                    }
                }
                note = "Zastosowano zmiany. Zapisz, aby opublikować je dla użytkowników.";
                scheduleAutoSave();
                render();
            } catch (Exception error) {
                toast("Nieprawidłowe właściwości: " + safeMessage(error));
            }
        }));
        editorBody.addView(button("Usuń element", false, () -> {
            new AlertDialog.Builder(activity).setTitle("Usunąć element?")
                    .setMessage("Tej operacji nie można cofnąć po zapisaniu.")
                    .setNegativeButton("Anuluj", null)
                    .setPositiveButton("Usuń", (d, w) -> {
                        remember();
                        try { item.put("deleted", true); } catch (JSONException ignored) { }
                        selectedId = null; render(); scheduleAutoSave();
                    }).show();
        }));
        addGap(editorBody, 10);
    }

    private View fieldLabel(String label, EditText field) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(label, 11, MUTED, true);
        box.addView(title);
        box.addView(field);
        return box;
    }

    private void add(String type) {
        try {
            remember();
            String id = "builder:app-" + System.currentTimeMillis();
            int count = elements.length();
            JSONObject c = new JSONObject();
            c.put("type", type);
            c.put("text", "text".equals(type) ? "Nowy tekst" : "button".equals(type) ? "Nowy przycisk" : "panel".equals(type) ? "Nowy panel" : "");
            c.put("href", "");
            c.put("image", JSONObject.NULL);
            c.put("x", 20); c.put("y", 24 + Math.min(count, 7) * 76);
            c.put("width", "shape".equals(type) ? 160 : "image".equals(type) ? 240 : 220);
            c.put("height", "shape".equals(type) ? 90 : "image".equals(type) ? 150 : 72);
            JSONObject item = new JSONObject();
            item.put("created", c);
            item.put("style", new JSONObject().put("color", "#FFFFFF")
                    .put("backgroundColor", "button".equals(type) ? "#45DCC0" : "#16303C")
                    .put("borderColor", "#45DCC0").put("borderRadius", "16px").put("fontSize", "16sp"));
            elements.put(id, item);
            selectedId = id;
            note = "Dodano element. Przeciągnij go na planszy i ustaw właściwości.";
            render();
            if ("image".equals(type)) chooseImage();
        } catch (JSONException error) { toast("Nie udało się dodać elementu."); }
    }

    private void chooseImage() {
        if (selectedId == null) { toast("Najpierw zaznacz element."); return; }
        JSONObject item = elements.optJSONObject(selectedId);
        JSONObject created = item == null ? null : item.optJSONObject("created");
        boolean targetLogo = created == null && selectedId.startsWith("target:") && selectedId.endsWith(".logo");
        if (!targetLogo && (created == null || !"image".equals(created.optString("type")))) {
            toast("Grafikę można przypisać do elementu typu Obraz lub logo ekranu.");
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        activity.startActivityForResult(intent, REQUEST_IMAGE);
    }

    private void applyImage(Uri uri) {
        io.execute(() -> {
            try (InputStream input = activity.getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IllegalStateException("Nie można odczytać grafiki.");
                Bitmap bitmap = BitmapFactory.decodeStream(input);
                if (bitmap == null) throw new IllegalArgumentException("Nieprawidłowy plik graficzny.");
                int maxSide = 1440;
                float scale = Math.min(1f, maxSide / (float) Math.max(bitmap.getWidth(), bitmap.getHeight()));
                Bitmap resized = scale < 1f ? Bitmap.createScaledBitmap(bitmap,
                        Math.max(1, Math.round(bitmap.getWidth() * scale)),
                        Math.max(1, Math.round(bitmap.getHeight() * scale)), true) : bitmap;
                String data = null;
                for (int quality = 88; quality >= 48; quality -= 8) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    resized.compress(Bitmap.CompressFormat.JPEG, quality, out);
                    byte[] bytes = out.toByteArray();
                    if (bytes.length <= 1_850_000) {
                        data = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP);
                        break;
                    }
                }
                if (data == null) throw new IllegalArgumentException("Grafika jest zbyt duża. Wybierz mniejszy obraz.");
                final String finalData = data;
                activity.runOnUiThread(() -> {
                    if (closed || selectedId == null) return;
                    remember();
                    JSONObject item = elements.optJSONObject(selectedId);
                    JSONObject created = item == null ? null : item.optJSONObject("created");
                    if (created != null) {
                        try { created.put("image", finalData); item.put("image", finalData); } catch (JSONException ignored) { }
                    } else if (item != null && selectedId.startsWith("target:") && selectedId.endsWith(".logo")) {
                        try { item.put("image", finalData); } catch (JSONException ignored) { }
                    }
                    note = "Grafika podmieniona. Zapisz, aby opublikować ją w aplikacji.";
                    render(); scheduleAutoSave();
                });
            } catch (Exception error) {
                activity.runOnUiThread(() -> toast("Nie udało się wczytać grafiki: " + safeMessage(error)));
            }
        });
    }

    private void remember() {
        undo.addLast(elements.toString());
        while (undo.size() > 80) undo.removeFirst();
        redo.clear();
    }
    private void undo() {
        if (undo.isEmpty()) { toast("Brak zmian do cofnięcia."); return; }
        try {
            redo.addLast(elements.toString());
            elements = new JSONObject(undo.removeLast());
            selectedId = null; render(); scheduleAutoSave();
        } catch (JSONException ignored) { }
    }
    private void redo() {
        if (redo.isEmpty()) { toast("Brak zmian do przywrócenia."); return; }
        try {
            undo.addLast(elements.toString());
            elements = new JSONObject(redo.removeLast());
            selectedId = null; render(); scheduleAutoSave();
        } catch (JSONException ignored) { }
    }
    private boolean hasChanges() { return !elements.toString().equals(savedJson); }

    private void unlockSelected() {
        if (selectedId == null) { toast("Najpierw zaznacz element."); return; }
        JSONObject item = elements.optJSONObject(selectedId);
        if (item == null) return;
        String action = item.optString("action", "none");
        String target = item.optString("targetId", "");
        if (!ACTIONS.contains(action) || target.isEmpty()) {
            String href = item.optString("href", "");
            JSONObject created = item.optJSONObject("created");
            if (created != null) href = created.optString("href", href);
            if (href.startsWith("https://")) {
                try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(href))); }
                catch (Exception error) { toast("Nie można otworzyć tego adresu."); }
            } else toast("Wybrany element nie ma przypisanej funkcji.");
            return;
        }
        JSONObject destination = elements.optJSONObject(target);
        if (destination == null) { toast("Brak elementu docelowego."); return; }
        try {
            boolean hidden = destination.optBoolean("hidden");
            destination.put("hidden", "close".equals(action) || ("toggle".equals(action) && !hidden));
            render(); scheduleAutoSave();
        } catch (JSONException ignored) { }
    }

    private void scheduleAutoSave() {
        handler.removeCallbacks(autoSave);
        handler.postDelayed(autoSave, 1400);
    }

    private void save(boolean closeAfter, Runnable onSaved) {
        if (saving) { note = "Zapis jest już wykonywany."; render(); return; }
        if (!hasChanges()) {
            if (onSaved != null) onSaved.run();
            else if (closeAfter) exitCallback.accept(true);
            return;
        }
        saving = true;
        JSONObject payload = new JSONObject();
        try {
            payload.put("path", path);
            payload.put("document", new JSONObject().put("elements", new JSONObject(elements.toString())));
        } catch (JSONException error) { saving = false; toast("Nie można przygotować zapisu."); return; }
        String snapshot = elements.toString();
        note = "Zapisywanie zmian…";
        render();
        io.execute(() -> {
            boolean ok = false;
            String message;
            try {
                NativeApi.requestAt(NativeApi.UI_EDITOR_URL, "/v1/ui-editor", "POST", payload, token);
                ok = true; message = "Zapisano zmiany dla " + path + ".";
            } catch (Exception error) { message = "Błąd zapisu: " + safeMessage(error); }
            final boolean success = ok;
            final String result = message;
            activity.runOnUiThread(() -> {
                if (closed) return;
                saving = false;
                if (success) {
                    savedJson = snapshot;
                    note = result;
                    if (onSaved != null) onSaved.run();
                    else if (closeAfter) exitCallback.accept(true);
                } else note = result;
                render();
            });
        });
    }
    private void save(boolean closeAfter) { save(closeAfter, null); }

    public static void applyView(View view, JSONObject item, Activity context) {
        if (view == null || item == null || context == null) return;
        view.setVisibility(item.optBoolean("hidden") ? View.GONE : View.VISIBLE);
        JSONObject style = item.optJSONObject("style");
        if (style != null) {
            if (style.has("opacity")) view.setAlpha(parseOpacity(style));
            if (style.has("rotate")) {
                try { view.setRotation(Float.parseFloat(style.optString("rotate"))); } catch (Exception ignored) { }
            }
            if (style.has("scale")) {
                try {
                    float scale = Math.max(0.25f, Math.min(3f, Float.parseFloat(style.optString("scale"))));
                    view.setScaleX(scale); view.setScaleY(scale);
                } catch (Exception ignored) { }
            }
            if (style.has("translate")) {
                String[] xy = style.optString("translate").split(",");
                if (xy.length == 2) {
                    try {
                        view.setTranslationX(dpStatic(context, Float.parseFloat(xy[0].trim())));
                        view.setTranslationY(dpStatic(context, Float.parseFloat(xy[1].trim())));
                    } catch (Exception ignored) { }
                }
            }
            if (style.has("backgroundColor") || style.has("borderColor")) {
                int bg = parseColor(style.optString("backgroundColor", null), Color.TRANSPARENT);
                int border = parseColor(style.optString("borderColor", null), Color.TRANSPARENT);
                int borderWidth = parseDimension(style.optString("borderWidth", "1"), 1);
                view.setBackground(roundStatic(context, bg, parseRadius(style), border, borderWidth));
            }
            ViewGroup.LayoutParams lp = view.getLayoutParams();
            if (lp != null && (style.has("width") || style.has("height"))) {
                if (style.has("width")) lp.width = dpStatic(context, parseDimension(style.optString("width"), lp.width));
                if (style.has("height")) lp.height = dpStatic(context, parseDimension(style.optString("height"), lp.height));
                view.setLayoutParams(lp);
            }
        }
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            if (item.has("text") && !item.optString("text", "").isEmpty()) text.setText(item.optString("text"));
            if (style != null) {
                if (style.has("color")) text.setTextColor(parseColor(style.optString("color", null), text.getCurrentTextColor()));
                if (style.has("fontSize")) text.setTextSize(parseSize(style));
                if (style.has("textAlign")) {
                    String alignment = style.optString("textAlign", "");
                    text.setGravity("center".equalsIgnoreCase(alignment) ? Gravity.CENTER :
                            "right".equalsIgnoreCase(alignment) ? Gravity.RIGHT | Gravity.CENTER_VERTICAL :
                            "left".equalsIgnoreCase(alignment) ? Gravity.LEFT | Gravity.CENTER_VERTICAL : text.getGravity());
                }
                if (style.has("fontWeight")) {
                    text.setTypeface(Typeface.DEFAULT, "bold".equalsIgnoreCase(style.optString("fontWeight"))
                            ? Typeface.BOLD : Typeface.NORMAL);
                }
                if (style.has("letterSpacing")) {
                    try { text.setLetterSpacing(Float.parseFloat(style.optString("letterSpacing"))); } catch (Exception ignored) { }
                }
                if (style.has("padding")) {
                    int padding = dpStatic(context, parseDimension(style.optString("padding"), 0));
                    text.setPadding(padding, padding, padding, padding);
                }
            }
        } else if (view instanceof ImageView) {
            ImageView imageView = (ImageView) view;
            Bitmap bitmap = decodeImage(item.optString("image", ""));
            if (bitmap != null) imageView.setImageBitmap(bitmap);
            if (style != null && style.has("objectFit")) imageView.setScaleType(imageScale(style.optString("objectFit")));
        }
    }

    public static void appendRuntimeElements(Activity activity, LinearLayout body, JSONObject document,
                                              Map<String, View> targetViews, Consumer<String> openHref) {
        if (document == null || body == null) return;
        JSONObject elements = document.optJSONObject("elements");
        if (elements == null) return;
        JSONArray names = elements.names();
        if (names == null) return;
        FrameLayout layer = new FrameLayout(activity);
        layer.setClipChildren(false);
        int height = 100;
        Map<String, View> views = new HashMap<>();
        Map<String, JSONObject> data = new HashMap<>();
        for (int i = 0; i < names.length(); i++) {
            String id = names.optString(i);
            JSONObject item = elements.optJSONObject(id);
            JSONObject c = item == null ? null : item.optJSONObject("created");
            if (c == null || item.optBoolean("deleted")) continue;
            height = Math.max(height, Math.min(1500, c.optInt("y", 24) + c.optInt("height", 72) + 32));
            View v = runtimeView(activity, c, item);
            if (v == null) continue;
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    dpStatic(activity, clamp(c.optInt("width", 220), 24, 1000)),
                    dpStatic(activity, clamp(c.optInt("height", 72), 24, 1000)),
                    Gravity.TOP | Gravity.LEFT);
            lp.leftMargin = dpStatic(activity, clamp(c.optInt("x", 24), 0, 1000));
            lp.topMargin = dpStatic(activity, clamp(c.optInt("y", 24), 0, 1400));
            layer.addView(v, lp);
            applyView(v, item, activity);
            bindCountdown(v, item);
            views.put(id, v); data.put(id, item);
        }
        for (String id : views.keySet()) {
            View view = views.get(id);
            JSONObject item = data.get(id);
            view.setOnClickListener(v -> {
                String action = item.optString("action", "");
                String target = item.optString("targetId", "");
                View targetView = views.containsKey(target) ? views.get(target) :
                        targetViews == null ? null : targetViews.get(target);
                if (ACTIONS.contains(action) && targetView != null) {
                    JSONObject targetConfig = elements.optJSONObject(target);
                    boolean hidden = targetConfig != null
                            ? targetConfig.optBoolean("hidden")
                            : targetView.getVisibility() != View.VISIBLE;
                    boolean hide = "close".equals(action) || ("toggle".equals(action) && !hidden);
                    if (targetConfig != null) {
                        try { targetConfig.put("hidden", hide); } catch (JSONException ignored) { }
                    }
                    targetView.setVisibility(hide ? View.GONE : View.VISIBLE);
                    String animation = item.optString("openAnimation", "fade");
                    if (!hide && !"none".equals(animation)) {
                        targetView.setAlpha(0f);
                        targetView.animate().alpha(1f).setDuration("slide-up".equals(animation) ? 240 : 180).start();
                    }
                } else {
                    JSONObject c = item.optJSONObject("created");
                    String href = c == null ? item.optString("href", "") : c.optString("href", item.optString("href", ""));
                    if (openHref != null && !href.isEmpty()) openHref.accept(href);
                }
                String anim = item.optString("clickAnimation", "press");
                if (!"none".equals(anim)) {
                    float scale = "pulse".equals(anim) ? 1.05f : 0.96f;
                    view.animate().scaleX(scale).scaleY(scale).setDuration(80).withEndAction(() ->
                            view.animate().scaleX(1f).scaleY(1f).setDuration(100).start()).start();
                }
            });
        }
        if (views.size() > 0) {
            body.addView(layer, new LinearLayout.LayoutParams(-1, dpStatic(activity, height)));
        }
    }

    private static void bindCountdown(View view, JSONObject item) {
        if (!(view instanceof TextView) || !item.optBoolean("countdown")) return;
        String endValue = item.optString("countdownEnd", "");
        final long endMillis;
        try { endMillis = Instant.parse(endValue).toEpochMilli(); }
        catch (Exception ignored) { return; }
        JSONObject created = item.optJSONObject("created");
        final String prefix = created == null ? item.optString("text", "") : created.optString("text", "");
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (!view.isAttachedToWindow()) return;
            long remaining = Math.max(0L, endMillis - System.currentTimeMillis());
            long seconds = remaining / 1000L;
            long days = seconds / 86400L;
            long hours = (seconds % 86400L) / 3600L;
            long minutes = (seconds % 3600L) / 60L;
            long secs = seconds % 60L;
            String label = prefix.isEmpty() ? "Pozostało" : prefix;
            ((TextView) view).setText(String.format(Locale.getDefault(),
                    "%s · %dd %02dh %02dm %02ds", label, days, hours, minutes, secs));
            if (remaining > 0L) handler.postDelayed(tick[0], 1000L);
        };
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { handler.removeCallbacks(tick[0]); handler.post(tick[0]); }
            @Override public void onViewDetachedFromWindow(View v) { handler.removeCallbacks(tick[0]); }
        });
        if (view.isAttachedToWindow()) handler.post(tick[0]);
    }

    private static View runtimeView(Activity activity, JSONObject created, JSONObject item) {
        String type = created.optString("type", "text");
        JSONObject style = item.optJSONObject("style");
        int foreground = parseColor(style == null ? null : style.optString("color", null), WHITE);
        int background = parseColor(style == null ? null : style.optString("backgroundColor", null), SURFACE);
        int border = parseColor(style == null ? null : style.optString("borderColor", null), Color.TRANSPARENT);
        if ("image".equals(type)) {
            ImageView view = new ImageView(activity);
            Bitmap bitmap = decodeImage(created.optString("image", item.optString("image", "")));
            if (bitmap != null) view.setImageBitmap(bitmap);
            view.setScaleType(ImageView.ScaleType.CENTER_CROP);
            view.setBackground(roundStatic(activity, background, parseRadius(style), border));
            return view;
        }
        if ("shape".equals(type)) {
            View view = new View(activity);
            view.setBackground(roundStatic(activity, background, parseRadius(style), border));
            return view;
        }
        TextView view = new TextView(activity);
        String label = created.optString("text", "");
        if (label.isEmpty()) label = "button".equals(type) ? "Przycisk" : "panel".equals(type) ? "Panel" : "";
        view.setText(label);
        view.setTextColor(foreground);
        view.setTextSize(parseSize(style));
        view.setPadding(dpStatic(activity, 10), dpStatic(activity, 6), dpStatic(activity, 10), dpStatic(activity, 6));
        view.setGravity("button".equals(type) ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
        view.setBackground(roundStatic(activity, background, parseRadius(style), border));
        return view;
    }

    private void addText(LinearLayout parent, String value, int size, int color, boolean bold) {
        TextView view = text(value, size, color, bold);
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
    }
    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(value); view.setTextSize(size); view.setTextColor(color);
        view.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        view.setIncludeFontPadding(true);
        return view;
    }
    private EditText input(String hint, int type) {
        EditText view = new EditText(activity);
        view.setHint(hint); view.setInputType(type); view.setTextColor(WHITE); view.setHintTextColor(MUTED);
        view.setTextSize(13); view.setPadding(dp(12), dp(8), dp(12), dp(8));
        view.setBackground(round(SURFACE, 12, Color.rgb(56, 83, 95)));
        return view;
    }
    private View button(String label, boolean primary, Runnable action) {
        TextView view = text(label, 12, primary ? BG : WHITE, true);
        view.setGravity(Gravity.CENTER); view.setPadding(dp(10), dp(8), dp(10), dp(8));
        view.setMinHeight(dp(42));
        view.setBackground(round(primary ? ACCENT : SURFACE, 12, primary ? ACCENT : Color.rgb(59, 88, 98)));
        view.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(5);
        view.setLayoutParams(lp);
        return view;
    }
    private LinearLayout row() {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }
    private void addGap(LinearLayout parent, int size) {
        parent.addView(new View(activity), new LinearLayout.LayoutParams(1, dp(size)));
    }
    private GradientDrawable round(int color, int radius, int stroke) { return round(color, radius, stroke, 1); }
    private GradientDrawable round(int color, int radius, int stroke, int width) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius));
        if (stroke != Color.TRANSPARENT && width > 0) d.setStroke(dp(width), stroke);
        return d;
    }
    private int dp(float v) { return dpStatic(activity, v); }
    private static int dpStatic(Activity context, float v) { return Math.round(v * context.getResources().getDisplayMetrics().density); }
    private static GradientDrawable roundStatic(Activity context, int color, int radius, int stroke) {
        return roundStatic(context, color, radius, stroke, 1);
    }
    private static GradientDrawable roundStatic(Activity context, int color, int radius, int stroke, int strokeWidth) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dpStatic(context, radius));
        if (stroke != Color.TRANSPARENT && strokeWidth > 0) {
            drawable.setStroke(dpStatic(context, strokeWidth), stroke);
        }
        return drawable;
    }
    private float getDensity() { return activity.getResources().getDisplayMetrics().density; }
    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
    private void toast(String message) { android.widget.Toast.makeText(activity, message, android.widget.Toast.LENGTH_LONG).show(); }
    private String safeMessage(Exception error) { return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage(); }
    private String cleanHrefLocal(String value) {
        String v = value.trim();
        if (v.isEmpty() || (v.startsWith("/") && !v.startsWith("//")) || v.startsWith("https://")) return v;
        throw new IllegalArgumentException("Adres musi zaczynać się od / albo https://");
    }
    private static int parseColor(String value, int fallback) {
        try { return value == null || value.trim().isEmpty() ? fallback : Color.parseColor(value.trim()); }
        catch (Exception ignored) { return fallback; }
    }
    private static int parseDimension(String value, int fallback) {
        try {
            String normalized = value == null ? "" : value.trim().replace("dp", "").replace("px", "").replace("sp", "");
            return Integer.parseInt(normalized);
        } catch (Exception ignored) { return fallback; }
    }
    private static int parseSize(JSONObject style) {
        if (style == null) return 16;
        try { return Math.max(8, Math.min(64, Integer.parseInt(style.optString("fontSize", "16").replace("sp", "").replace("px", "")))); }
        catch (Exception ignored) { return 16; }
    }
    private static int parseRadius(JSONObject style) {
        if (style == null) return 14;
        try { return Math.max(0, Math.min(64, Integer.parseInt(style.optString("borderRadius", "14").replace("dp", "").replace("px", "")))); }
        catch (Exception ignored) { return 14; }
    }
    private static float parseOpacity(JSONObject style) {
        if (style == null) return 1f;
        try { return Math.max(0f, Math.min(1f, Float.parseFloat(style.optString("opacity", "1")))); }
        catch (Exception ignored) { return 1f; }
    }
    private static ImageView.ScaleType imageScale(String fit) {
        if ("contain".equalsIgnoreCase(fit)) return ImageView.ScaleType.FIT_CENTER;
        if ("fill".equalsIgnoreCase(fit)) return ImageView.ScaleType.FIT_XY;
        return ImageView.ScaleType.CENTER_CROP;
    }
    private static Bitmap decodeImage(String dataUri) {
        try {
            if (dataUri == null || !dataUri.startsWith("data:image/")) return null;
            int comma = dataUri.indexOf(',');
            if (comma < 0) return null;
            byte[] bytes = Base64.decode(dataUri.substring(comma + 1), Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Exception ignored) { return null; }
    }
}
