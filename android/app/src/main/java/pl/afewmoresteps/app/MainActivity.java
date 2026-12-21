package pl.afewmoresteps.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.osmdroid.config.Configuration;
import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;
import org.osmdroid.views.overlay.ScaleBarOverlay;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;

import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public class MainActivity extends Activity implements LocationListener {
    private static final int REQ_ACTIVITY = 8101;
    private static final int REQ_LOCATION = 8102;
    private static final int REQ_NOTIFICATIONS = 8103;
    public static final String ACTION_STEPS_UPDATED = "pl.afewmoresteps.app.ACTION_STEPS_UPDATED";

    private static final int BG = Color.rgb(8, 20, 29);
    private static final int SURFACE = Color.rgb(16, 35, 47);
    private static final int SURFACE_ALT = Color.rgb(21, 48, 57);
    private static final int MINT = Color.rgb(142, 240, 215);
    private static final int TEAL = Color.rgb(96, 225, 195);
    private static final int MUTED = Color.rgb(145, 169, 174);
    private static final int WHITE = Color.rgb(240, 248, 246);
    private static final int ORANGE = Color.rgb(255, 189, 124);
    private static final String OWNER_EMAIL = "bartoszekyt79@gmail.com";

    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final NumberFormat numberFormat = NumberFormat.getIntegerInstance(Locale.forLanguageTag("pl-PL"));

    private LinearLayout root;
    private LinearLayout bottomNav;
    private FrameLayout contentFrame;
    private String token = "";
    private String currentTab = "home";
    private String authMode = "login";
    private JSONObject currentUser = new JSONObject();
    private JSONObject activitySnapshot = new JSONObject();
    private JSONObject deviceSettings = new JSONObject();
    private JSONArray cities = new JSONArray();
    private JSONArray diaryEntries = new JSONArray();
    private JSONArray savedPlaces = new JSONArray();
    private JSONArray walkingRoutes = new JSONArray();
    private JSONArray achievements = new JSONArray();
    private JSONArray adminTrips = new JSONArray();

    private TextView homeSteps;
    private TextView homeDistance;
    private TextView homeCalories;
    private TextView homeMinutes;
    private TextView homeTotal;
    private TextView homeRecord;
    private TextView homeSensorStatus;
    private TextView mapRouteStatus;
    private TextView mapRouteButton;
    private TextView statsToday;
    private TextView statsWeek;
    private TextView statsMonth;
    private TextView statsTotal;
    private TextView statsRecord;

    private EditText diaryTitleInput;
    private EditText diaryPlaceInput;
    private EditText diaryBodyInput;
    private EditText cityInput;
    private EditText countryInput;
    private EditText strideInput;
    private EditText weightInput;
    private EditText tripCityInput;
    private EditText tripCountryInput;
    private EditText tripTargetInput;
    private Switch lowPowerSwitch;
    private Switch notificationsSwitch;

    private MapView mapView;
    private MyLocationNewOverlay myLocationOverlay;
    private Marker currentMarker;
    private LocationManager locationManager;
    private boolean locationUpdatesActive = false;
    private boolean pendingRouteStart = false;
    private boolean pendingShowLocation = false;
    private boolean firstLocationZoom = true;
    private final List<GeoPoint> visibleRoute = new ArrayList<>();
    private Polyline routeLine;
    private StepBarChart stepChart;
    private boolean stepsReceiverRegistered = false;
    private final Map<String, JSONObject> uiDocuments = new HashMap<>();
    private final Map<String, View> uiTargetViews = new HashMap<>();
    private NativeVisualEditor visualEditor;
    private final List<TextView> historyStepLabels = new ArrayList<>();
    private final List<String> historyStepDates = new ArrayList<>();

    private final BroadcastReceiver stepsReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            refreshLiveMetrics();
        }
    };

    private final Runnable liveUpdater = new Runnable() {
        @Override public void run() {
            if (!token.isEmpty()) refreshLiveMetrics();
            handler.postDelayed(this, 500);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window window = getWindow();
        window.setStatusBarColor(BG);
        window.setNavigationBarColor(Color.rgb(7, 17, 25));
        window.getDecorView().setSystemUiVisibility(0);
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setNavigationBarContrastEnforced(false);
            window.setStatusBarContrastEnforced(false);
        }

        Configuration.getInstance().load(getApplicationContext(), PreferenceManager.getDefaultSharedPreferences(this));
        Configuration.getInstance().setUserAgentValue(getPackageName());
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);

        token = StepsStore.token(this);
        if (token.isEmpty()) {
            showLogin(false);
        } else {
            showLoading();
            validateSavedSession();
        }
        handler.post(liveUpdater);
    }

    private void showLoading() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(BG);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.app_logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        box.addView(logo, new LinearLayout.LayoutParams(dp(108), dp(108)));
        TextView title = makeText("A Few More Steps", 23, WHITE, true);
        title.setGravity(Gravity.CENTER);
        box.addView(title);
        TextView status = makeText("Przygotowuję Twoje konto…", 13, MUTED, false);
        status.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(8);
        box.addView(status, sp);
        setContentView(box);
        applySafeInsets(box);
    }

    private void validateSavedSession() {
        request(() -> Api.request("/auth/me", "GET", null, token), result -> {
            JSONObject user = result.optJSONObject("user");
            if (user == null) user = result;
            currentUser = user;
            persistUser(user);
            startStepCounter();
            showMain();
            loadAllData();
        }, error -> {
            if (error.toLowerCase(Locale.ROOT).contains("sesja") ||
                error.toLowerCase(Locale.ROOT).contains("zaloguj")) {
                clearSession();
                showLogin(false);
            } else {
                currentUser = cachedUser();
                showMain();
                loadAllData();
                toast("Tryb offline. Dane z serwera zostaną odświeżone po połączeniu.");
            }
        });
    }

    private JSONObject cachedUser() {
        JSONObject user = new JSONObject();
        try {
            SharedPreferences p = StepsStore.prefs(this);
            user.put("email", p.getString("auth_email", ""));
            user.put("role", p.getBoolean("is_admin", false) ? "admin" : "user");
        } catch (Exception ignored) { }
        return user;
    }

    private void persistUser(JSONObject user) {
        String email = user.optString("email", StepsStore.email(this));
        String role = user.optString("role", "");
        boolean admin = OWNER_EMAIL.equalsIgnoreCase(email) || "admin".equalsIgnoreCase(role);
        StepsStore.prefs(this).edit()
                .putString("auth_email", email)
                .putBoolean("is_admin", admin)
                .apply();
    }

    private boolean isAdmin() {
        String email = currentUser.optString("email", StepsStore.email(this));
        return OWNER_EMAIL.equalsIgnoreCase(email) || StepsStore.admin(this);
    }

    private void showLogin(boolean register) {
        authMode = register ? "register" : "login";
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setPadding(dp(24), dp(28), dp(24), dp(28));
        page.setBackgroundColor(BG);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        scroll.addView(page);
        setContentView(scroll);
        applySafeInsets(scroll);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.app_logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(112), dp(112));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = dp(10);
        page.addView(logo, lp);

        TextView brand = makeText("A Few More Steps", 28, WHITE, true);
        brand.setGravity(Gravity.CENTER);
        page.addView(brand);
        TextView subtitle = makeText("Każdy krok prowadzi dalej.", 14, MUTED, false);
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subp = new LinearLayout.LayoutParams(-1, -2);
        subp.topMargin = dp(6);
        subp.bottomMargin = dp(28);
        page.addView(subtitle, subp);

        LinearLayout form = card();
        page.addView(form);
        addText(form, register ? "Zrób pierwszy krok." : "Miło Cię widzieć.", 22, WHITE, true);
        addText(form, register ? "Utwórz konto przez adres e-mail i hasło." :
                "Zaloguj się do swojego konta, aby zobaczyć postępy.", 13, MUTED, false);
        addGap(form, 20);
        addText(form, "Adres e-mail", 12, MUTED, true);
        EditText email = field("Adres e-mail", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        email.setSingleLine(true);
        form.addView(email, fullWidth());
        addGap(form, 12);
        addText(form, "Hasło", 12, MUTED, true);
        EditText password = field("Hasło", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setSingleLine(true);
        form.addView(password, fullWidth());
        addGap(form, 18);
        TextView submit = actionButton(register ? "Utwórz konto" : "Zaloguj się", true);
        form.addView(submit, fullWidth());
        TextView error = makeText("", 12, ORANGE, false);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(-1, -2);
        ep.topMargin = dp(10);
        form.addView(error, ep);

        submit.setOnClickListener(v -> {
            String mail = email.getText().toString().trim().toLowerCase(Locale.ROOT);
            String pass = password.getText().toString();
            if (mail.isEmpty() || !mail.contains("@") || pass.length() < 8) {
                error.setText("Podaj prawidłowy e-mail i hasło zawierające co najmniej 8 znaków.");
                return;
            }
            submit.setEnabled(false);
            submit.setAlpha(.65f);
            error.setText("Łączenie z serwerem…");
            JSONObject body = new JSONObject();
            try { body.put("email", mail); body.put("password", pass); } catch (Exception ignored) { }
            request(() -> Api.request(register ? "/auth/register" : "/auth/login", "POST", body, null), result -> {
                String newToken = result.optString("token", "");
                if (newToken.isEmpty()) {
                    error.setText("Serwer nie zwrócił tokenu logowania.");
                    submit.setEnabled(true);
                    submit.setAlpha(1f);
                    return;
                }
                token = newToken;
                JSONObject user = result.optJSONObject("user");
                if (user == null) user = new JSONObject();
                currentUser = user;
                StepsStore.prefs(this).edit()
                        .putString("auth_token", token)
                        .putString("auth_email", user.optString("email", mail))
                        .putBoolean("is_admin", OWNER_EMAIL.equalsIgnoreCase(user.optString("email", mail)) ||
                                "admin".equalsIgnoreCase(user.optString("role", "")))
                        .apply();
                if (user.optString("email", "").isEmpty()) {
                    request(() -> Api.request("/auth/me", "GET", null, token), me -> {
                        currentUser = me.optJSONObject("user") == null ? me : me.optJSONObject("user");
                        persistUser(currentUser);
                        finishLogin();
                    }, err -> finishLogin());
                } else {
                    persistUser(user);
                    finishLogin();
                }
            }, err -> {
                error.setText(err);
                submit.setEnabled(true);
                submit.setAlpha(1f);
            });
        });

        TextView switchMode = makeText(register ? "Masz już konto? Zaloguj się" : "Nie masz jeszcze konta? Utwórz konto",
                13, MINT, true);
        switchMode.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams smp = new LinearLayout.LayoutParams(-1, dp(54));
        smp.topMargin = dp(12);
        form.addView(switchMode, smp);
        switchMode.setOnClickListener(v -> showLogin(!register));

        TextView foot = makeText("Darmowy krokomierz i dziennik spacerów.", 12, MUTED, false);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, -2);
        fp.topMargin = dp(18);
        page.addView(foot, fp);
    }

    private void finishLogin() {
        startStepCounter();
        showMain();
        loadAllData();
    }

    private void clearSession() {
        token = "";
        currentUser = new JSONObject();
        StepsStore.prefs(this).edit().remove("auth_token").remove("auth_email").putBoolean("is_admin", false).apply();
    }

    private void logout() {
        final String oldToken = token;
        io.execute(() -> {
            try { Api.request("/auth/logout", "POST", new JSONObject(), oldToken); } catch (Exception ignored) { }
            runOnUiThread(() -> {
                stopService(new Intent(this, StepCounterService.class));
                clearSession();
                showLogin(false);
            });
        });
    }

    private void startStepCounter() {
        if (token.isEmpty()) return;
        if (Build.VERSION.SDK_INT >= 29 && checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
            requestActivityPermissionIfNeeded();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
        }
        try {
            Intent service = new Intent(this, StepCounterService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service);
            else startService(service);
        } catch (Exception e) {
            toast("Nie udało się uruchomić krokomierza: " + e.getMessage());
        }
    }

    private void requestActivityPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 29 &&
                checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACTIVITY_RECOGNITION}, REQ_ACTIVITY);
        } else {
            startStepCounter();
        }
    }

    private void showMain() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        contentFrame = new FrameLayout(this);
        root.addView(contentFrame, new LinearLayout.LayoutParams(-1, 0, 1));
        bottomNav = new LinearLayout(this);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setGravity(Gravity.CENTER);
        bottomNav.setPadding(dp(7), dp(6), dp(7), dp(7));
        bottomNav.setBackground(drawable(Color.rgb(7,17,25), Color.rgb(33,58,66), 0, 0));
        root.addView(bottomNav, new LinearLayout.LayoutParams(-1, dp(64)));
        setContentView(root);
        applySafeInsets(root);
        loadCachedUiDocuments();
        populateBottomNav();
        showTab("home");
        loadUiDocuments();
    }

    private void populateBottomNav() {
        bottomNav.removeAllViews();
        addNavItem("home", "⌂", "Start");
        addNavItem("stats", "▥", "Statystyki");
        addNavItem("map", "⌖", "Mapa");
        addNavItem("diary", "▤", "Dziennik");
        addNavItem("more", "⋯", "Więcej");
    }

    private void addNavItem(String tab, String icon, String label) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(2), dp(4), dp(2), dp(4));
        TextView ico = makeText(icon, 22, tab.equals(currentTab) ? MINT : MUTED, true);
        ico.setGravity(Gravity.CENTER);
        TextView name = makeText(label, 10, tab.equals(currentTab) ? MINT : MUTED, true);
        name.setGravity(Gravity.CENTER);
        item.addView(ico);
        item.addView(name);
        item.setBackground(tab.equals(currentTab) ? drawable(Color.rgb(21,54,56), 0, 0, 15) : drawable(BG, 0, 0, 15));
        item.setOnClickListener(v -> showTab(tab));
        bottomNav.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
    }

    private void showTab(String tab) {
        if (contentFrame == null) return;
        currentTab = tab;
        uiTargetViews.clear();
        if (!"stats".equals(tab)) stepChart = null;
        populateBottomNav();
        View screen;
        switch (tab) {
            case "stats": screen = buildStatsScreen(); break;
            case "map": screen = buildMapScreen(); break;
            case "diary": screen = buildDiaryScreen(); break;
            case "more": screen = buildMoreScreen(); break;
            default: screen = buildHomeScreen(); currentTab = "home"; break;
        }
        if (screen instanceof ScrollView) {
            NativeVisualEditor.appendRuntimeElements(this, pageBody((ScrollView) screen),
                    uiDocuments.get(uiPathForTab()), uiTargetViews, this::openEditorHref);
        }
        contentFrame.removeAllViews();
        contentFrame.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        populateBottomNav();
    }

    private ScrollView page() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackgroundColor(BG);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(10), dp(16), dp(12));
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        scroll.setTag(body);
        return scroll;
    }

    private LinearLayout pageBody(ScrollView scroll) { return (LinearLayout) scroll.getTag(); }

    private void addHeader(LinearLayout parent, String title, String subtitle) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.app_logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        row.addView(logo, new LinearLayout.LayoutParams(dp(42), dp(42)));
        applyUi(logo, currentTab + ".logo", false);
        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setPadding(dp(10), 0, 0, 0);
        TextView headerTitle = makeText(title, 21, WHITE, true);
        TextView headerSubtitle = makeText(subtitle, 11, MUTED, false);
        applyUi(headerTitle, currentTab + ".title", true);
        applyUi(headerSubtitle, currentTab + ".subtitle", true);
        titleBox.addView(headerTitle);
        titleBox.addView(headerSubtitle);
        row.addView(titleBox, new LinearLayout.LayoutParams(0, -2, 1));
        TextView account = makeText("●", 13, MINT, true);
        account.setGravity(Gravity.CENTER);
        account.setBackground(drawable(SURFACE_ALT, 0, 0, 30));
        row.addView(account, new LinearLayout.LayoutParams(dp(36), dp(36)));
        parent.addView(row, fullWidth());
        addGap(parent, 14);
    }

    private ScrollView buildHomeScreen() {
        ScrollView scroll = page();
        LinearLayout body = pageBody(scroll);
        addHeader(body, "A Few More Steps", "Każdy krok prowadzi dalej.");
        LinearLayout hero = card();
        body.addView(hero, fullWidth());
        applyUi(hero, "home.heroCard", false);
        TextView heroLabel = addText(hero, "AKTYWNOŚĆ NA ŻYWO", 10, TEAL, true);
        applyUi(heroLabel, "home.heroLabel", true);
        homeSteps = addText(hero, fmt(currentTodaySteps()), 56, MINT, true);
        homeSteps.setLetterSpacing(-0.04f);
        applyUiDynamicText(homeSteps, "home.steps");
        TextView stepLabel = addText(hero, "kroków dzisiaj", 14, MUTED, false);
        applyUi(stepLabel, "home.stepsLabel", true);
        addGap(hero, 12);
        homeSensorStatus = addText(hero, "KROKOMIERZ URUCHAMIA SIĘ…", 10, TEAL, true);
        applyUi(homeSensorStatus, "home.sensorStatus", true);
        addGap(hero, 18);
        LinearLayout metrics = row();
        hero.addView(metrics, fullWidth());
        homeDistance = metricBlock(metrics, "0,00 km", "Dystans", "home.distance");
        homeCalories = metricBlock(metrics, "0 kcal", "Kalorie", "home.calories");
        homeMinutes = metricBlock(metrics, "0 min", "Aktywny czas", "home.minutes");
        addGap(body, 12);

        LinearLayout totals = row();
        body.addView(totals, fullWidth());
        LinearLayout totalCard = card();
        LinearLayout recordCard = card();
        applyUi(totalCard, "home.totalCard", false);
        applyUi(recordCard, "home.recordCard", false);
        totals.addView(totalCard, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams rc = new LinearLayout.LayoutParams(0, -1, 1);
        rc.leftMargin = dp(8);
        totals.addView(recordCard, rc);
        applyUi(addText(totalCard, "ŁĄCZNIE", 10, MUTED, true), "home.totalLabel", true);
        homeTotal = addText(totalCard, fmt(StepsStore.total(this)), 24, WHITE, true);
        applyUiDynamicText(homeTotal, "home.total");
        applyUi(addText(totalCard, "zarejestrowanych kroków", 10, MUTED, false), "home.totalDescription", true);
        applyUi(addText(recordCard, "TWÓJ REKORD", 10, MUTED, true), "home.recordLabel", true);
        homeRecord = addText(recordCard, fmt(StepsStore.record(this)), 24, WHITE, true);
        applyUiDynamicText(homeRecord, "home.record");
        applyUi(addText(recordCard, "najwięcej w jeden dzień", 10, MUTED, false), "home.recordDescription", true);

        addGap(body, 14);
        LinearLayout quick = card();
        body.addView(quick, fullWidth());
        applyUi(quick, "home.quickCard", false);
        applyUi(addText(quick, "Wszystko w jednym miejscu", 17, WHITE, true), "home.quickTitle", true);
        applyUi(addText(quick, "Sprawdź historię, zapisz odwiedzone miasto lub rozpocznij spacer na mapie.", 12, MUTED, false), "home.quickDescription", true);
        addGap(quick, 12);
        LinearLayout quickRow = row();
        quick.addView(quickRow, fullWidth());
        TextView statsBtn = actionButton("Statystyki", false);
        TextView mapBtn = actionButton("Otwórz mapę", false);
        quickRow.addView(statsBtn, new LinearLayout.LayoutParams(0, dp(46), 1));
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, dp(46), 1);
        mp.leftMargin = dp(8);
        quickRow.addView(mapBtn, mp);
        statsBtn.setOnClickListener(v -> showTab("stats"));
        mapBtn.setOnClickListener(v -> showTab("map"));
        applyUi(statsBtn, "home.statsButton", true);
        applyUi(mapBtn, "home.mapButton", true);

        addGap(body, 14);
        LinearLayout citiesCard = card();
        body.addView(citiesCard, fullWidth());
        applyUi(citiesCard, "home.citiesCard", false);
        LinearLayout cityTitle = row();
        citiesCard.addView(cityTitle, fullWidth());
        TextView homeCitiesTitle = makeText("Odwiedzone miasta", 16, WHITE, true);
        cityTitle.addView(homeCitiesTitle, new LinearLayout.LayoutParams(0, -2, 1));
        applyUi(homeCitiesTitle, "home.citiesTitle", true);
        TextView allCities = makeText("Zobacz mapę  ›", 11, MINT, true);
        cityTitle.addView(allCities);
        allCities.setOnClickListener(v -> showTab("map"));
        applyUi(allCities, "home.citiesLink", true);
        addCityPreview(citiesCard, 3);

        updateHomeMetrics();
        return scroll;
    }

    private TextView metricBlock(LinearLayout parent, String value, String label) {
        return metricBlock(parent, value, label, null);
    }

    private TextView metricBlock(LinearLayout parent, String value, String label, String elementId) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(dp(9), dp(10), dp(9), dp(8));
        block.setBackground(drawable(Color.rgb(22,48,57), Color.rgb(43,75,79), 1, 15));
        parent.addView(block, new LinearLayout.LayoutParams(0, -2, 1));
        TextView v = addText(block, value, 18, WHITE, true);
        TextView caption = addText(block, label, 10, MUTED, false);
        if (elementId != null) {
            applyUi(block, elementId + ".card", false);
            applyUiDynamicText(v, elementId);
            applyUi(caption, elementId + ".label", true);
        }
        return v;
    }

    private ScrollView buildStatsScreen() {
        ScrollView scroll = page();
        LinearLayout body = pageBody(scroll);
        addHeader(body, "Statystyki", "Historia Twojej aktywności.");
        LinearLayout summary = card();
        body.addView(summary, fullWidth());
        applyUi(summary, "stats.summaryCard", false);
        applyUi(addText(summary, "Podsumowanie", 17, WHITE, true), "stats.summary", true);
        LinearLayout r1 = row();
        summary.addView(r1, fullWidth());
        statsToday = metricBlock(r1, fmt(currentTodaySteps()), "Dzisiaj", "stats.today");
        statsWeek = metricBlock(r1, "0", "Ostatnie 7 dni", "stats.week");
        statsMonth = metricBlock(r1, "0", "Ostatnie 30 dni", "stats.month");
        addGap(summary, 8);
        LinearLayout r2 = row();
        summary.addView(r2, fullWidth());
        statsTotal = metricBlock(r2, "0", "Wszystkie kroki", "stats.total");
        statsRecord = metricBlock(r2, fmt(StepsStore.record(this)), "Rekord dzienny", "stats.record");

        addGap(body, 14);
        LinearLayout chartCard = card();
        body.addView(chartCard, fullWidth());
        applyUi(chartCard, "stats.chartCard", false);
        applyUi(addText(chartCard, "Ostatnie 7 dni", 16, WHITE, true), "stats.chartTitle", true);
        applyUi(addText(chartCard, "Liczba kroków zarejestrowanych każdego dnia.", 11, MUTED, false), "stats.chartDescription", true);
        addGap(chartCard, 10);
        stepChart = new StepBarChart(this);
        chartCard.addView(stepChart, new LinearLayout.LayoutParams(-1, dp(170)));
        addGap(body, 14);
        LinearLayout historyCard = card();
        body.addView(historyCard, fullWidth());
        applyUi(historyCard, "stats.historyCard", false);
        applyUi(addText(historyCard, "Historia aktywności", 16, WHITE, true), "stats.historyTitle", true);
        applyUi(addText(historyCard, "Dane pochodzą z czujnika telefonu i synchronizacji konta.", 11, MUTED, false), "stats.historyDescription", true);
        addGap(historyCard, 10);
        addHistoryRows(historyCard, 30);
        updateStatsMetrics();
        return scroll;
    }

    private void addHistoryRows(LinearLayout parent, int limit) {
        historyStepLabels.clear();
        historyStepDates.clear();
        JSONArray h = activitySnapshot.optJSONArray("history");
        if (h == null || h.length() == 0) {
            for (int i = 0; i < Math.min(limit, 7); i++) {
                Calendar c = Calendar.getInstance();
                c.add(Calendar.DAY_OF_YEAR, -i);
                String isoDate = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.getTime());
                long steps = stepsForIsoDate(isoDate);
                if (steps == 0 && i > 0) continue;
                LinearLayout item = row();
                parent.addView(item, fullWidth());
                addText(item, new SimpleDateFormat("dd.MM.yyyy", Locale.forLanguageTag("pl-PL")).format(c.getTime()), 12, WHITE, true);
                TextView count = makeText(fmt(steps) + " kroków", 12, MUTED, false);
                item.addView(count);
                historyStepLabels.add(count);
                historyStepDates.add(isoDate);
                addDivider(parent);
            }
            if (parent.getChildCount() <= 3) addText(parent, "Historia pojawi się po zarejestrowaniu kroków.", 12, MUTED, false);
            return;
        }
        int start = Math.max(0, h.length() - limit);
        for (int i = h.length() - 1; i >= start; i--) {
            JSONObject x = h.optJSONObject(i);
            if (x == null) continue;
            LinearLayout item = row();
            item.setGravity(Gravity.CENTER_VERTICAL);
            parent.addView(item, fullWidth());
            addText(item, displayDate(x.optString("activity_date", "")), 12, WHITE, true);
            String isoDate = x.optString("activity_date", "");
            TextView count = makeText(fmt(stepsForIsoDate(isoDate)) + " kroków", 12, MUTED, false);
            item.addView(count);
            historyStepLabels.add(count);
            historyStepDates.add(isoDate);
            addDivider(parent);
        }
    }

    private void updateStatsMetrics() {
        if (statsToday == null || statsWeek == null || statsMonth == null || statsTotal == null || statsRecord == null) return;
        long todaySteps = currentTodaySteps();
        long week = sumHistory(7), month = sumHistory(30);
        statsToday.setText(fmt(todaySteps)); applyUiDynamicText(statsToday, "stats.today");
        statsWeek.setText(fmt(week)); applyUiDynamicText(statsWeek, "stats.week");
        statsMonth.setText(fmt(month)); applyUiDynamicText(statsMonth, "stats.month");
        statsTotal.setText(fmt(Math.max(StepsStore.total(this), activitySnapshot.optLong("total_steps",0)))); applyUiDynamicText(statsTotal, "stats.total");
        JSONObject record = activitySnapshot.optJSONObject("record");
        long best = Math.max(StepsStore.record(this), record == null ? 0 : record.optLong("best_daily_steps"));
        statsRecord.setText(fmt(best)); applyUiDynamicText(statsRecord, "stats.record");
        for (int i = 0; i < historyStepLabels.size() && i < historyStepDates.size(); i++) {
            historyStepLabels.get(i).setText(fmt(stepsForIsoDate(historyStepDates.get(i))) + " kroków");
        }
    }

    private long stepsForIsoDate(String isoDate) {
        if (isoDate == null || !isoDate.matches("\\d{4}-\\d{2}-\\d{2}")) return 0;
        String key = isoDate.replace("-", "");
        long local = StepsStore.stepsForDate(this, key);
        long server = 0;
        JSONArray history = activitySnapshot.optJSONArray("history");
        if (history != null) {
            for (int i = 0; i < history.length(); i++) {
                JSONObject item = history.optJSONObject(i);
                if (item != null && isoDate.equals(item.optString("activity_date", ""))) {
                    server = Math.max(server, item.optLong("steps", 0));
                }
            }
        }
        JSONObject today = activitySnapshot.optJSONObject("activity");
        if (today != null && isoDate.equals(today.optString("activity_date", ""))) {
            server = Math.max(server, today.optLong("steps", 0));
        }
        return Math.max(local, server);
    }

    private long currentTodaySteps() {
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        return Math.max(StepsStore.today(this), stepsForIsoDate(today));
    }

    private void refreshLiveMetrics() {
        updateHomeMetrics();
        if ("stats".equals(currentTab)) updateStatsMetrics();
        if (stepChart != null) stepChart.invalidate();
    }

    private long sumHistory(int days) {
        long sum = 0;
        for (int day = 0; day < Math.min(days, 3650); day++) {
            Calendar c = Calendar.getInstance();
            c.add(Calendar.DAY_OF_YEAR, -day);
            String iso = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.getTime());
            sum += stepsForIsoDate(iso);
        }
        return sum;
    }

    private ScrollView buildMapScreen() {
        ScrollView scroll = page();
        LinearLayout body = pageBody(scroll);
        addHeader(body, "Mapa i lokalizacja", "Odkrywaj miejsca i zapisuj swoje trasy.");
        LinearLayout routeCard = card();
        body.addView(routeCard, fullWidth());
        applyUi(routeCard, "map.routeCard", false);
        applyUi(addText(routeCard, "Śledzenie spaceru", 17, WHITE, true), "map.routeTitle", true);
        mapRouteStatus = addText(routeCard, isRouteActive() ? "Trasa jest aktualnie rejestrowana." : "Licz trasę GPS w czasie spaceru.", 12, MUTED, false);
        applyUi(mapRouteStatus, "map.routeStatus", true);
        addGap(routeCard, 10);
        mapRouteButton = actionButton(isRouteActive() ? "Zakończ spacer" : "Rozpocznij spacer", true);
        routeCard.addView(mapRouteButton, fullWidth());
        mapRouteButton.setOnClickListener(v -> {
            if (isRouteActive()) stopRoute();
            else beginRoute();
        });
        applyUi(mapRouteButton, "map.routeButton", true);

        addGap(body, 12);
        LinearLayout mapCard = card();
        body.addView(mapCard, fullWidth());
        applyUi(mapCard, "map.mapCard", false);
        LinearLayout mapTitle = row();
        mapCard.addView(mapTitle, fullWidth());
        TextView mapHeading = makeText("Mapa OpenStreetMap", 16, WHITE, true);
        mapTitle.addView(mapHeading, new LinearLayout.LayoutParams(0, -2, 1));
        applyUi(mapHeading, "map.mapTitle", true);
        TextView locate = makeText("Moja pozycja  ⌖", 11, MINT, true);
        mapTitle.addView(locate);
        locate.setOnClickListener(v -> showCurrentLocation());
        applyUi(locate, "map.locateButton", true);
        applyUi(addText(mapCard, "Przytrzymaj mapę, aby zapisać wybrane miejsce.", 11, MUTED, false), "map.mapHint", true);
        addGap(mapCard, 10);

        mapView = new MapView(this);
        mapView.setTileSource(TileSourceFactory.MAPNIK);
        mapView.setMultiTouchControls(true);
        mapView.setBuiltInZoomControls(true);
        mapView.setMinZoomLevel(3.0);
        mapView.setMaxZoomLevel(19.0);
        mapView.getController().setZoom(6.0);
        mapView.getController().setCenter(new GeoPoint(52.1, 19.4));
        mapView.setBackgroundColor(Color.rgb(14,32,41));
        mapView.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(330)));
        mapCard.addView(mapView);

        ScaleBarOverlay scale = new ScaleBarOverlay(mapView);
        mapView.getOverlays().add(scale);
        myLocationOverlay = new MyLocationNewOverlay(new GpsMyLocationProvider(this), mapView);
        if (checkLocationPermission()) {
            try { myLocationOverlay.enableMyLocation(); } catch (Exception ignored) { }
        }
        mapView.getOverlays().add(myLocationOverlay);
        mapView.onResume();
        mapView.getOverlays().add(new MapEventsOverlay(new MapEventsReceiver() {
            @Override public boolean singleTapConfirmedHelper(GeoPoint p) { return false; }
            @Override public boolean longPressHelper(GeoPoint p) {
                runOnUiThread(() -> askSavePlace(p));
                return true;
            }
        }));
        addMapMarkers();
        mapView.invalidate();

        addGap(body, 12);
        LinearLayout cityCard = card();
        body.addView(cityCard, fullWidth());
        applyUi(cityCard, "map.citiesCard", false);
        applyUi(addText(cityCard, "Odwiedzone miasta", 16, WHITE, true), "map.citiesTitle", true);
        applyUi(addText(cityCard, "Dodawaj miejsca, które odwiedziłeś. Pojawią się w Twojej historii.", 11, MUTED, false), "map.citiesDescription", true);
        addGap(cityCard, 8);
        cityInput = field("Nazwa miasta", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        countryInput = field("Kraj", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        cityCard.addView(cityInput, fullWidth());
        addGap(cityCard, 8);
        cityCard.addView(countryInput, fullWidth());
        addGap(cityCard, 10);
        TextView addCity = actionButton("Dodaj odwiedzone miasto", false);
        cityCard.addView(addCity, fullWidth());
        addCity.setOnClickListener(v -> addCity());
        applyUi(addCity, "map.addCityButton", true);
        addGap(cityCard, 10);
        addCityPreview(cityCard, 100);

        addGap(body, 12);
        LinearLayout placesCard = card();
        body.addView(placesCard, fullWidth());
        applyUi(placesCard, "map.placesCard", false);
        applyUi(addText(placesCard, "Zapisane miejsca", 16, WHITE, true), "map.placesTitle", true);
        addPlacesList(placesCard);
        addGap(body, 12);
        LinearLayout routesCard = card();
        body.addView(routesCard, fullWidth());
        applyUi(routesCard, "map.routesCard", false);
        applyUi(addText(routesCard, "Ostatnie trasy", 16, WHITE, true), "map.routesTitle", true);
        addRoutesList(routesCard);

        if (checkLocationPermission()) loadLastLocation();
        return scroll;
    }

    private ScrollView buildDiaryScreen() {
        ScrollView scroll = page();
        LinearLayout body = pageBody(scroll);
        addHeader(body, "Dziennik spacerów", "Zapisuj wspomnienia z drogi.");
        LinearLayout form = card();
        body.addView(form, fullWidth());
        applyUi(form, "diary.formCard", false);
        applyUi(addText(form, "Nowy wpis", 17, WHITE, true), "diary.formTitle", true);
        diaryTitleInput = field("Tytuł wpisu", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        form.addView(diaryTitleInput, fullWidth());
        addGap(form, 8);
        diaryPlaceInput = field("Miejsce / miasto", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        form.addView(diaryPlaceInput, fullWidth());
        addGap(form, 8);
        diaryBodyInput = field("Co chcesz zapamiętać?", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        diaryBodyInput.setSingleLine(false);
        diaryBodyInput.setMinLines(4);
        diaryBodyInput.setGravity(Gravity.TOP | Gravity.START);
        form.addView(diaryBodyInput, new LinearLayout.LayoutParams(-1, dp(112)));
        addGap(form, 10);
        TextView save = actionButton("Zapisz wpis", true);
        form.addView(save, fullWidth());
        save.setOnClickListener(v -> saveDiaryEntry());
        applyUi(save, "diary.saveButton", true);
        addGap(body, 14);
        LinearLayout entriesCard = card();
        body.addView(entriesCard, fullWidth());
        applyUi(entriesCard, "diary.entriesCard", false);
        applyUi(addText(entriesCard, "Twoje wpisy", 16, WHITE, true), "diary.entriesTitle", true);
        addDiaryEntries(entriesCard);
        return scroll;
    }

    private ScrollView buildMoreScreen() {
        ScrollView scroll = page();
        LinearLayout body = pageBody(scroll);
        addHeader(body, "Więcej", "Konto, ustawienia i odznaki.");
        LinearLayout account = card();
        body.addView(account, fullWidth());
        applyUi(account, "more.accountCard", false);
        applyUi(addText(account, "Twoje konto", 16, WHITE, true), "more.accountTitle", true);
        applyUi(addText(account, currentUser.optString("email", StepsStore.email(this)), 13, MINT, true), "more.accountEmail", true);
        applyUi(addText(account, isAdmin() ? "Administrator" : "Użytkownik", 11, MUTED, false), "more.accountRole", true);
        addGap(body, 12);

        LinearLayout settings = card();
        body.addView(settings, fullWidth());
        applyUi(settings, "more.settingsCard", false);
        applyUi(addText(settings, "Ustawienia krokomierza", 16, WHITE, true), "more.settings", true);
        applyUi(addText(settings, "Dostosuj pomiar do swojego sposobu chodzenia.", 11, MUTED, false), "more.settingsDescription", true);
        addGap(settings, 10);
        applyUi(addText(settings, "Długość kroku (cm)", 12, MUTED, true), "more.strideLabel", true);
        strideInput = field("72", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        strideInput.setText(String.valueOf(StepsStore.strideCm(this)));
        settings.addView(strideInput, fullWidth());
        addGap(settings, 8);
        applyUi(addText(settings, "Masa ciała (kg)", 12, MUTED, true), "more.weightLabel", true);
        weightInput = field("70", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        weightInput.setText(String.valueOf(StepsStore.weightKg(this)));
        settings.addView(weightInput, fullWidth());
        addGap(settings, 8);
        lowPowerSwitch = new Switch(this);
        lowPowerSwitch.setText("Oszczędzanie energii");
        lowPowerSwitch.setTextColor(WHITE);
        lowPowerSwitch.setChecked(deviceSettings.optBoolean("low_power_mode", false));
        settings.addView(lowPowerSwitch, fullWidth());
        applyUi(lowPowerSwitch, "more.lowPowerSwitch", true);
        notificationsSwitch = new Switch(this);
        notificationsSwitch.setText("Powiadomienia o działaniu krokomierza");
        notificationsSwitch.setTextColor(WHITE);
        notificationsSwitch.setChecked(deviceSettings.optBoolean("notifications_enabled", true));
        settings.addView(notificationsSwitch, fullWidth());
        applyUi(notificationsSwitch, "more.notificationsSwitch", true);
        addGap(settings, 10);
        TextView saveSettings = actionButton("Zapisz ustawienia", true);
        settings.addView(saveSettings, fullWidth());
        saveSettings.setOnClickListener(v -> saveSettings());
        applyUi(saveSettings, "more.saveSettingsButton", true);

        addGap(body, 12);
        LinearLayout awards = card();
        body.addView(awards, fullWidth());
        applyUi(awards, "more.awardsCard", false);
        applyUi(addText(awards, "Osiągnięcia", 16, WHITE, true), "more.achievements", true);
        addAchievements(awards);

        if (isAdmin()) {
            addGap(body, 12);
            buildAdminPanel(body);
        }
        addGap(body, 12);
        TextView logout = actionButton("Wyloguj się", false);
        body.addView(logout, fullWidth());
        logout.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Wylogować się?")
                .setMessage("Krokomierz na tym urządzeniu zostanie zatrzymany.")
                .setNegativeButton("Anuluj", null)
                .setPositiveButton("Wyloguj", (d,w) -> logout())
                .show());
        applyUi(logout, "more.logout", true);
        return scroll;
    }

    private void buildAdminPanel(LinearLayout parent) {
        LinearLayout admin = card();
        parent.addView(admin, fullWidth());
        applyUi(admin, "more.adminCard", false);
        LinearLayout title = row();
        admin.addView(title, fullWidth());
        TextView adminHeading = makeText("Panel administratora", 16, WHITE, true);
        title.addView(adminHeading, new LinearLayout.LayoutParams(0,-2,1));
        applyUi(adminHeading, "more.adminTitle", true);
        TextView badge = makeText("ADMIN", 10, ORANGE, true);
        title.addView(badge);
        applyUi(addText(admin, "Zarządzaj wyprawami widocznymi w aplikacji.", 11, MUTED, false), "more.adminDescription", true);
        addGap(admin, 8);
        tripCityInput = field("Miasto wyprawy", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        admin.addView(tripCityInput, fullWidth());
        addGap(admin, 8);
        tripCountryInput = field("Kraj", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        admin.addView(tripCountryInput, fullWidth());
        addGap(admin, 8);
        tripTargetInput = field("Cel kroków", InputType.TYPE_CLASS_NUMBER);
        tripTargetInput.setText("100000");
        admin.addView(tripTargetInput, fullWidth());
        addGap(admin, 10);
        TextView create = actionButton("Utwórz wyprawę", true);
        admin.addView(create, fullWidth());
        create.setOnClickListener(v -> createTrip());
        applyUi(create, "more.createTripButton", true);
        addGap(admin, 12);
        TextView openEditor = actionButton("🧩 Edytor wyglądu aplikacji", true);
        admin.addView(openEditor, fullWidth());
        openEditor.setOnClickListener(v -> openVisualEditor());
        applyUi(openEditor, "more.openEditorButton", true);
        addGap(admin, 8);
        addAdminTrips(admin);
        buildAdminResetPanel(parent);
    }

    private void buildAdminResetPanel(LinearLayout parent) {
        TextView reset = actionButton("Zaawansowane: reset danych", false);
        reset.setTextSize(12);
        parent.addView(reset, fullWidth());
        reset.setOnClickListener(v -> showAdminResetCodeDialog());
        applyUi(reset, "more.resetButton", true);
    }

    private void showAdminResetCodeDialog() {
        if (!isAdmin()) { toast("Brak uprawnień administratora."); return; }
        EditText codeInput = field("8-cyfrowy kod administratora", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        codeInput.setTransformationMethod(PasswordTransformationMethod.getInstance());
        new AlertDialog.Builder(this)
                .setTitle("Zabezpieczony reset")
                .setMessage("Podaj kod administratora, aby otworzyć narzędzia resetowania.")
                .setView(codeInput)
                .setNegativeButton("Anuluj", null)
                .setPositiveButton("Dalej", (dialog, which) -> {
                    String code = codeInput.getText().toString().trim();
                    if (!code.matches("[0-9]{8}")) {
                        toast("Kod musi zawierać dokładnie 8 cyfr.");
                        return;
                    }
                    showAdminResetOptions(code);
                })
                .show();
    }

    private void showAdminResetOptions(String code) {
        String[] labels = {
                "1. Reset tylko dzisiejszych kroków",
                "2. Reset wszystkich kroków",
                "3. Reset całego konta"
        };
        String[] modes = {"daily", "all", "account"};
        new AlertDialog.Builder(this)
                .setTitle("Wybierz zakres resetu")
                .setItems(labels, (dialog, which) -> requestAdminReset(modes[which], code))
                .setNegativeButton("Anuluj", null)
                .show();
    }

    private void requestAdminReset(String mode, String code) {
        if (!isAdmin()) { toast("Brak uprawnień administratora."); return; }
        String title;
        String message;
        if ("daily".equals(mode)) {
            title = "Zresetować dzisiejsze kroki?";
            message = "Dzisiejszy wynik, dystans, kalorie i aktywny czas zostaną wyzerowane. Pozostała historia zostanie zachowana.";
        } else if ("all".equals(mode)) {
            title = "Zresetować wszystkie kroki?";
            message = "Historia kroków, suma, rekord i liczba kroków na zapisanych trasach zostaną wyzerowane. Dziennik, mapa i konto pozostaną.";
        } else {
            title = "Zresetować całe konto?";
            message = "Zostaną wyczyszczone statystyki, trasy, odwiedzone miasta, wpisy dziennika, zapisane miejsca, osiągnięcia i wyprawy. Konto, logowanie i uprawnienia administratora pozostaną.";
        }
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton("Anuluj", null)
                .setPositiveButton("Potwierdź reset", (dialog, which) -> executeAdminReset(mode, code))
                .show();
    }

    private void executeAdminReset(String mode, String code) {
        JSONObject body = new JSONObject();
        try {
            body.put("mode", mode);
            body.put("code", code);
            body.put("date", new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()));
        } catch (Exception ignored) { }
        request(() -> NativeApi.requestAt(NativeApi.RESET_URL, "/v1/admin/reset-steps", "POST", body, token), result -> {
            if ("daily".equals(mode)) {
                StepsStore.resetToday(this);
            } else if ("all".equals(mode)) {
                StepsStore.resetAllSteps(this);
                StepsStore.prefs(this).edit().remove("cached_activity").apply();
            } else {
                StepsStore.resetAccountData(this);
                cities = new JSONArray();
                diaryEntries = new JSONArray();
                savedPlaces = new JSONArray();
                walkingRoutes = new JSONArray();
                achievements = new JSONArray();
                adminTrips = new JSONArray();
                deviceSettings = new JSONObject();
                stopService(new Intent(this, RouteTrackingService.class));
                stopService(new Intent(this, StepCounterService.class));
                handler.postDelayed(this::startStepCounter, 450);
            }
            activitySnapshot = new JSONObject();
            updateHomeMetrics();
            updateStatsMetrics();
            if (stepChart != null) stepChart.invalidate();
            toast("Reset został wykonany.");
            loadAllData();
        }, this::toast);
    }

    private void addAchievements(LinearLayout parent) {
        if (achievements == null || achievements.length() == 0) {
            addText(parent, "Osiągnięcia pojawią się wraz z postępami.", 12, MUTED, false);
            return;
        }
        for (int i=0;i<achievements.length();i++) {
            JSONObject a = achievements.optJSONObject(i);
            if (a == null) continue;
            LinearLayout item = row();
            item.setGravity(Gravity.CENTER_VERTICAL);
            parent.addView(item, fullWidth());
            TextView mark = makeText(a.optBoolean("unlocked") ? "✦" : "○", 21,
                    a.optBoolean("unlocked") ? MINT : MUTED, true);
            item.addView(mark, new LinearLayout.LayoutParams(dp(32), dp(34)));
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.addView(makeText(a.optString("title"), 13, WHITE, true));
            info.addView(makeText(a.optString("description"), 10, MUTED, false));
            item.addView(info, new LinearLayout.LayoutParams(0,-2,1));
            addDivider(parent);
        }
    }

    private void addAdminTrips(LinearLayout parent) {
        if (adminTrips == null || adminTrips.length() == 0) {
            addText(parent, "Nie dodano jeszcze żadnych wypraw.", 12, MUTED, false);
            return;
        }
        for (int i=0;i<adminTrips.length();i++) {
            JSONObject t = adminTrips.optJSONObject(i);
            if (t == null) continue;
            LinearLayout item = card();
            item.setPadding(dp(12), dp(12), dp(12), dp(12));
            item.setBackground(drawable(SURFACE_ALT, Color.rgb(45,76,81), 1, 14));
            parent.addView(item, fullWidth());
            addText(item, t.optString("city_name") + ", " + t.optString("country_name"), 13, WHITE, true);
            addText(item, fmt(t.optLong("target_steps")) + " kroków · " + t.optString("status"), 11, MUTED, false);
            String id = t.optString("id");
            TextView status = actionButton("Zmień status", false);
            item.addView(status, fullWidth());
            status.setOnClickListener(v -> changeTripStatus(id, t.optString("status")));
            addGap(parent, 7);
        }
    }

    private void addDiaryEntries(LinearLayout parent) {
        if (diaryEntries == null || diaryEntries.length() == 0) {
            addText(parent, "Nie ma jeszcze wpisów. Zapisz pierwsze wspomnienie.", 12, MUTED, false);
            return;
        }
        for (int i=0;i<diaryEntries.length();i++) {
            JSONObject entry = diaryEntries.optJSONObject(i);
            if (entry == null) continue;
            LinearLayout item = card();
            item.setPadding(dp(12), dp(12), dp(12), dp(12));
            item.setBackground(drawable(SURFACE_ALT, Color.rgb(43,73,78), 1, 15));
            parent.addView(item, fullWidth());
            LinearLayout head = row();
            item.addView(head, fullWidth());
            head.addView(makeText(entry.optString("title", "Spacer"), 15, WHITE, true), new LinearLayout.LayoutParams(0,-2,1));
            TextView date = makeText(displayIso(entry.optString("created_at", entry.optString("created", ""))), 10, MUTED, false);
            head.addView(date);
            String place = entry.optString("city_name", entry.optString("place", ""));
            if (!place.isEmpty()) addText(item, place + (entry.optString("country_name").isEmpty() ? "" : ", " + entry.optString("country_name")), 11, MINT, true);
            addText(item, entry.optString("body", ""), 12, MUTED, false);
            String id = entry.optString("id");
            if (!id.isEmpty()) {
                TextView delete = actionButton("Usuń wpis", false);
                item.addView(delete, fullWidth());
                delete.setOnClickListener(v -> deleteDiaryEntry(id));
            }
            addGap(parent, 8);
        }
    }

    private void addCityPreview(LinearLayout parent, int limit) {
        if (cities == null || cities.length() == 0) {
            addText(parent, "Nie masz jeszcze zapisanych miast.", 12, MUTED, false);
            return;
        }
        int count = Math.min(limit, cities.length());
        for (int i=0;i<count;i++) {
            JSONObject c = cities.optJSONObject(i);
            if (c == null) continue;
            String name = c.optString("city_name", "Miasto");
            String country = c.optString("country_name", "");
            LinearLayout line = row();
            line.setGravity(Gravity.CENTER_VERTICAL);
            parent.addView(line, fullWidth());
            TextView left = makeText("●", 9, TEAL, true);
            line.addView(left, new LinearLayout.LayoutParams(dp(18), -2));
            line.addView(makeText(name + (country.isEmpty() ? "" : ", " + country), 12, WHITE, true),
                    new LinearLayout.LayoutParams(0,-2,1));
            line.addView(makeText(displayIso(c.optString("visited_at","")), 10, MUTED, false));
            addDivider(parent);
        }
        if (cities.length() > count) addText(parent, "i " + (cities.length()-count) + " kolejnych", 10, MUTED, false);
    }

    private void addPlacesList(LinearLayout parent) {
        if (savedPlaces == null || savedPlaces.length() == 0) {
            addText(parent, "Przytrzymaj wybrane miejsce na mapie, aby je zapisać.", 11, MUTED, false);
            return;
        }
        for (int i=0;i<Math.min(savedPlaces.length(), 20);i++) {
            JSONObject p = savedPlaces.optJSONObject(i);
            if (p == null) continue;
            LinearLayout line = row();
            line.setGravity(Gravity.CENTER_VERTICAL);
            parent.addView(line, fullWidth());
            line.addView(makeText(p.optString("name"), 12, WHITE, true), new LinearLayout.LayoutParams(0,-2,1));
            TextView delete = makeText("Usuń", 10, ORANGE, true);
            line.addView(delete);
            String id = p.optString("id");
            delete.setOnClickListener(v -> deletePlace(id));
            addDivider(parent);
        }
    }

    private void addRoutesList(LinearLayout parent) {
        if (walkingRoutes == null || walkingRoutes.length() == 0) {
            addText(parent, "Zapisane spacery pojawią się tutaj po zakończeniu trasy GPS.", 11, MUTED, false);
            return;
        }
        for (int i=0;i<Math.min(walkingRoutes.length(), 12);i++) {
            JSONObject r = walkingRoutes.optJSONObject(i);
            if (r == null) continue;
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.VERTICAL);
            parent.addView(line, fullWidth());
            addText(line, r.optString("title", "Spacer"), 12, WHITE, true);
            double km = r.optDouble("distance_m",0) / 1000.0;
            addText(line, String.format(Locale.forLanguageTag("pl-PL"), "%.2f km · %s kroków · %s",
                    km, fmt(r.optLong("steps")), r.optString("status")), 10, MUTED, false);
            addDivider(parent);
        }
    }

    private void addMapMarkers() {
        if (mapView == null) return;
        for (int i=0;i<savedPlaces.length();i++) {
            JSONObject p = savedPlaces.optJSONObject(i);
            if (p == null) continue;
            double lat = p.optDouble("latitude", Double.NaN), lon = p.optDouble("longitude", Double.NaN);
            if (Double.isNaN(lat) || Double.isNaN(lon)) continue;
            Marker marker = new Marker(mapView);
            marker.setPosition(new GeoPoint(lat,lon));
            marker.setTitle(p.optString("name"));
            marker.setSnippet(p.optString("address"));
            marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            mapView.getOverlays().add(marker);
        }
        for (int i=0;i<cities.length();i++) {
            JSONObject c = cities.optJSONObject(i);
            if (c == null) continue;
            double lat = c.optDouble("latitude", Double.NaN), lon = c.optDouble("longitude", Double.NaN);
            if (Double.isNaN(lat) || Double.isNaN(lon)) continue;
            Marker marker = new Marker(mapView);
            marker.setPosition(new GeoPoint(lat,lon));
            marker.setTitle(c.optString("city_name"));
            marker.setSnippet(c.optString("country_name"));
            marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            mapView.getOverlays().add(marker);
        }
    }

    private void askSavePlace(GeoPoint point) {
        EditText name = field("Nazwa miejsca", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        new AlertDialog.Builder(this)
                .setTitle("Zapisz miejsce")
                .setMessage(String.format(Locale.forLanguageTag("pl-PL"), "%.5f, %.5f", point.getLatitude(), point.getLongitude()))
                .setView(name)
                .setNegativeButton("Anuluj", null)
                .setPositiveButton("Zapisz", (d,w) -> {
                    String value = name.getText().toString().trim();
                    if (value.isEmpty()) { toast("Podaj nazwę miejsca."); return; }
                    JSONObject body = new JSONObject();
                    try {
                        body.put("name", value);
                        body.put("category", "saved");
                        body.put("latitude", point.getLatitude());
                        body.put("longitude", point.getLongitude());
                    } catch (Exception ignored) { }
                    request(() -> NativeApi.request("/v1/places","POST",body,token), result -> {
                        toast("Miejsce zapisane.");
                        loadAllData();
                    }, this::toast);
                }).show();
    }

    private void showCurrentLocation() {
        if (!checkLocationPermission()) {
            pendingShowLocation = true;
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
            return;
        }
        loadLastLocation();
    }

    private boolean checkLocationPermission() {
        return Build.VERSION.SDK_INT < 23 ||
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void loadLastLocation() {
        if (locationManager == null || !checkLocationPermission()) return;
        Location best = null;
        try { best = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER); } catch (Exception ignored) { }
        try {
            Location network = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            if (network != null && (best == null || network.getTime() > best.getTime())) best = network;
        } catch (Exception ignored) { }
        if (best != null) moveMapTo(best);
        if (!locationUpdatesActive) {
            try {
                if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER))
                    locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 10000, 10, this);
                if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                    locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 15000, 15, this);
                locationUpdatesActive = true;
            } catch (Exception ignored) { }
        }
    }

    private void moveMapTo(Location location) {
        if (mapView == null) return;
        GeoPoint point = new GeoPoint(location.getLatitude(), location.getLongitude());
        mapView.getController().animateTo(point);
        if (firstLocationZoom) {
            mapView.getController().setZoom(15.0);
            firstLocationZoom = false;
        }
        if (currentMarker == null) {
            currentMarker = new Marker(mapView);
            currentMarker.setTitle("Moja lokalizacja");
            currentMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            mapView.getOverlays().add(currentMarker);
        }
        currentMarker.setPosition(point);
        mapView.invalidate();
    }

    @Override public void onLocationChanged(Location location) {
        if (location != null) moveMapTo(location);
    }
    @Override public void onProviderEnabled(String provider) { }
    @Override public void onProviderDisabled(String provider) { }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }

    private boolean isRouteActive() {
        return !StepsStore.prefs(this).getString("active_route_id", "").isEmpty();
    }

    private void beginRoute() {
        if (!checkLocationPermission()) {
            pendingRouteStart = true;
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
            return;
        }
        if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            toast("Włącz lokalizację GPS w telefonie.");
            return;
        }
        JSONObject payload = new JSONObject();
        try { payload.put("title", "Spacer " + new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("pl-PL")).format(new Date())); }
        catch (Exception ignored) { }
        request(() -> NativeApi.request("/v1/routes","POST",payload,token), result -> {
            JSONObject route = result.optJSONObject("route");
            if (route == null) { toast("Nie udało się rozpocząć trasy."); return; }
            String id = route.optString("id");
            long stepsStart = StepsStore.total(this);
            StepsStore.prefs(this).edit().putString("active_route_id", id)
                    .putLong("active_route_start_steps", stepsStart)
                    .putLong("active_route_distance_m", 0).apply();
            Intent service = new Intent(this, RouteTrackingService.class);
            service.setAction(RouteTrackingService.ACTION_START);
            service.putExtra("route_id", id);
            service.putExtra("steps_start", stepsStart);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service); else startService(service);
            toast("Trasa rozpoczęta. Miłego spaceru!");
            showTab("map");
        }, this::toast);
    }

    private void stopRoute() {
        Intent service = new Intent(this, RouteTrackingService.class);
        service.setAction(RouteTrackingService.ACTION_STOP);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(service); else startService(service);
        toast("Kończę i zapisuję trasę…");
        waitForRouteFinish(0);
    }

    private void waitForRouteFinish(int attempt) {
        if (!isRouteActive() || attempt >= 40) {
            loadAllData();
            if ("map".equals(currentTab)) showTab("map");
            return;
        }
        handler.postDelayed(() -> waitForRouteFinish(attempt + 1), 750);
    }

    private void addCity() {
        String city = cityInput == null ? "" : cityInput.getText().toString().trim();
        String country = countryInput == null ? "" : countryInput.getText().toString().trim();
        if (city.isEmpty() || country.isEmpty()) { toast("Podaj miasto i kraj."); return; }
        JSONObject payload = new JSONObject();
        try { payload.put("city_name",city); payload.put("country_name",country); }
        catch (Exception ignored) { }
        request(() -> Api.request("/cities","POST",payload,token), result -> {
            toast("Miasto dodane do historii.");
            loadAllData();
        }, this::toast);
    }

    private void saveDiaryEntry() {
        String title = diaryTitleInput == null ? "" : diaryTitleInput.getText().toString().trim();
        String place = diaryPlaceInput == null ? "" : diaryPlaceInput.getText().toString().trim();
        String note = diaryBodyInput == null ? "" : diaryBodyInput.getText().toString().trim();
        if (title.isEmpty() && note.isEmpty()) { toast("Dodaj tytuł lub treść wpisu."); return; }
        JSONObject payload = new JSONObject();
        try { payload.put("title",title); payload.put("place",place); payload.put("body",note); }
        catch (Exception ignored) { }
        request(() -> NativeApi.request("/v1/diary","POST",payload,token), result -> {
            if (diaryTitleInput != null) diaryTitleInput.setText("");
            if (diaryPlaceInput != null) diaryPlaceInput.setText("");
            if (diaryBodyInput != null) diaryBodyInput.setText("");
            toast("Wpis zapisany na Twoim koncie.");
            loadAllData();
        }, this::toast);
    }

    private void deleteDiaryEntry(String id) {
        new AlertDialog.Builder(this).setTitle("Usunąć wpis?")
                .setNegativeButton("Anuluj",null)
                .setPositiveButton("Usuń",(d,w) -> request(
                        () -> NativeApi.request("/v1/diary/" + id,"DELETE",null,token),
                        result -> loadAllData(), this::toast)).show();
    }

    private void deletePlace(String id) {
        request(() -> NativeApi.request("/v1/places/" + id,"DELETE",null,token),
                result -> loadAllData(), this::toast);
    }

    private void saveSettings() {
        double stride = parseDouble(strideInput == null ? "72" : strideInput.getText().toString(),72);
        double weight = parseDouble(weightInput == null ? "70" : weightInput.getText().toString(),70);
        if (stride < 35 || stride > 140 || weight < 25 || weight > 350) {
            toast("Sprawdź długość kroku i masę ciała.");
            return;
        }
        boolean lowPower = lowPowerSwitch != null && lowPowerSwitch.isChecked();
        boolean notifications = notificationsSwitch == null || notificationsSwitch.isChecked();
        JSONObject body = new JSONObject();
        try {
            body.put("stride_length_cm",stride);
            body.put("weight_kg",weight);
            body.put("low_power_mode",lowPower);
            body.put("notifications_enabled",notifications);
        } catch (Exception ignored) { }
        request(() -> NativeApi.request("/v1/settings","PUT",body,token), result -> {
            StepsStore.prefs(this).edit().putFloat("stride_cm",(float)stride).putFloat("weight_kg",(float)weight).apply();
            deviceSettings = result.optJSONObject("settings") == null ? body : result.optJSONObject("settings");
            SyncWorker.sync(this);
            toast("Ustawienia zapisane.");
        }, this::toast);
    }

    private void createTrip() {
        if (!isAdmin()) { toast("Brak uprawnień."); return; }
        String city = tripCityInput == null ? "" : tripCityInput.getText().toString().trim();
        String country = tripCountryInput == null ? "" : tripCountryInput.getText().toString().trim();
        long target = (long)parseDouble(tripTargetInput == null ? "100000" : tripTargetInput.getText().toString(),100000);
        if (city.isEmpty() || country.isEmpty() || target < 100) { toast("Uzupełnij dane wyprawy."); return; }
        JSONObject body = new JSONObject();
        try { body.put("city_name",city); body.put("country_name",country); body.put("target_steps",target); }
        catch (Exception ignored) { }
        request(() -> Api.request("/admin/trips","POST",body,token), result -> {
            tripCityInput.setText(""); tripCountryInput.setText("");
            toast("Wyprawa została utworzona.");
            loadTrips();
        }, this::toast);
    }

    private void changeTripStatus(String id, String current) {
        String[] statuses = {"planned","active","completed","cancelled"};
        String[] labels = {"Planowana","Aktywna","Zakończona","Anulowana"};
        new AlertDialog.Builder(this).setTitle("Zmień status wyprawy").setItems(labels,(d,which) -> {
            JSONObject body = new JSONObject();
            try { body.put("status",statuses[which]); } catch (Exception ignored) { }
            request(() -> Api.request("/admin/trips/" + id,"PATCH",body,token),
                    result -> loadTrips(), this::toast);
        }).setNegativeButton("Anuluj",null).show();
    }

    private void loadTrips() {
        if (!isAdmin()) return;
        io.execute(() -> {
            try {
                JSONObject r = Api.request("/admin/trips","GET",null,token);
                JSONArray result = r.optJSONArray("trips");
                runOnUiThread(() -> { adminTrips = result == null ? new JSONArray() : result; if ("more".equals(currentTab)) showTab("more"); });
            } catch (Exception e) { runOnUiThread(() -> toast(e.getMessage())); }
        });
    }

    private void loadAllData() {
        if (token.isEmpty()) return;
        io.execute(() -> {
            JSONObject a = null, c = null, d = null, p = null, r = null, s = null, ach = null;
            try { a = Api.request("/activity","GET",null,token); } catch (Exception ignored) { }
            try { c = Api.request("/cities","GET",null,token); } catch (Exception ignored) { }
            try { d = NativeApi.request("/v1/diary","GET",null,token); } catch (Exception ignored) { }
            try { p = NativeApi.request("/v1/places","GET",null,token); } catch (Exception ignored) { }
            try { r = NativeApi.request("/v1/routes","GET",null,token); } catch (Exception ignored) { }
            try { s = NativeApi.request("/v1/settings","GET",null,token); } catch (Exception ignored) { }
            try { ach = NativeApi.request("/v1/achievements","GET",null,token); } catch (Exception ignored) { }
            final JSONObject fa = a, fc = c, fs = s;
            final JSONArray fd = d == null ? null : d.optJSONArray("entries");
            final JSONArray fp = p == null ? null : p.optJSONArray("places");
            final JSONArray fr = r == null ? null : r.optJSONArray("routes");
            final JSONArray fch = ach == null ? null : ach.optJSONArray("achievements");
            runOnUiThread(() -> {
                SharedPreferences prefs = StepsStore.prefs(this);
                if (fa != null) { activitySnapshot = fa; prefs.edit().putString("cached_activity",fa.toString()).apply(); }
                else try { activitySnapshot = new JSONObject(prefs.getString("cached_activity","{}")); } catch(Exception ignored) { }
                if (fc != null) { cities = fc.optJSONArray("cities") == null ? new JSONArray() : fc.optJSONArray("cities"); prefs.edit().putString("cached_cities",cities.toString()).apply(); }
                else try { cities = new JSONArray(prefs.getString("cached_cities","[]")); } catch(Exception ignored) { }
                if (fd != null) { diaryEntries = fd; prefs.edit().putString("cached_diary",fd.toString()).apply(); }
                else try { diaryEntries = new JSONArray(prefs.getString("cached_diary","[]")); } catch(Exception ignored) { }
                if (fp != null) { savedPlaces = fp; prefs.edit().putString("cached_places",fp.toString()).apply(); }
                else try { savedPlaces = new JSONArray(prefs.getString("cached_places","[]")); } catch(Exception ignored) { }
                if (fr != null) { walkingRoutes = fr; prefs.edit().putString("cached_routes",fr.toString()).apply(); }
                else try { walkingRoutes = new JSONArray(prefs.getString("cached_routes","[]")); } catch(Exception ignored) { }
                if (fch != null) { achievements = fch; prefs.edit().putString("cached_achievements",fch.toString()).apply(); }
                else try { achievements = new JSONArray(prefs.getString("cached_achievements","[]")); } catch(Exception ignored) { }
                if (fs != null) {
                    deviceSettings = fs.optJSONObject("settings") == null ? new JSONObject() : fs.optJSONObject("settings");
                    prefs.edit().putString("cached_settings",deviceSettings.toString()).apply();
                    try {
                        StepsStore.prefs(this).edit()
                                .putFloat("stride_cm",(float)deviceSettings.optDouble("stride_length_cm",72))
                                .putFloat("weight_kg",(float)deviceSettings.optDouble("weight_kg",70)).apply();
                    } catch (Exception ignored) { }
                } else {
                    try { deviceSettings = new JSONObject(prefs.getString("cached_settings","{}")); } catch(Exception ignored) { }
                }
                if (isAdmin()) loadTrips();
                updateHomeMetrics();
                updateStatsMetrics();
                if ("map".equals(currentTab) || "diary".equals(currentTab) || "more".equals(currentTab)) showTab(currentTab);
            });
        });
    }

    private void updateHomeMetrics() {
        long steps = currentTodaySteps();
        double stride = StepsStore.strideCm(this);
        double weight = StepsStore.weightKg(this);
        double km = steps * stride / 100000.0;
        long calories = Math.round(steps * weight * 0.0005);
        long minutes = Math.round(steps / 100.0);
        if (homeSteps != null) { homeSteps.setText(fmt(steps)); applyUiDynamicText(homeSteps, "home.steps"); }
        if (homeDistance != null) { homeDistance.setText(String.format(Locale.forLanguageTag("pl-PL"),"%.2f km",km)); applyUiDynamicText(homeDistance, "home.distance"); }
        if (homeCalories != null) { homeCalories.setText(fmt(calories) + " kcal"); applyUiDynamicText(homeCalories, "home.calories"); }
        if (homeMinutes != null) { homeMinutes.setText(fmt(minutes) + " min"); applyUiDynamicText(homeMinutes, "home.minutes"); }
        if (homeTotal != null) { homeTotal.setText(fmt(Math.max(StepsStore.total(this),activitySnapshot.optLong("total_steps",0)))); applyUiDynamicText(homeTotal, "home.total"); }
        if (homeRecord != null) {
            JSONObject record = activitySnapshot.optJSONObject("record");
            homeRecord.setText(fmt(Math.max(StepsStore.record(this),record == null ? 0 : record.optLong("best_daily_steps"))));
            applyUiDynamicText(homeRecord, "home.record");
        }
        if (homeSensorStatus != null) {
            boolean ready = StepsStore.prefs(this).getBoolean("sensor_ready",false);
            String mode = StepsStore.prefs(this).getString("sensor_mode","");
            homeSensorStatus.setText(ready ? ("KROKOMIERZ AKTYWNY · " + (mode.contains("step") ? "CZUJNIK SYSTEMOWY" : "FILTR RUCHU")) : "OCZEKIWANIE NA CZUJNIK");
            applyUi(homeSensorStatus, "home.sensorStatus", true);
        }
        if (mapRouteStatus != null && isRouteActive()) {
            long distance = StepsStore.prefs(this).getLong("active_route_distance_m",0);
            long routeStart = StepsStore.prefs(this).getLong("active_route_start_steps", 0);
            long routeSteps = Math.max(0, StepsStore.total(this) - routeStart);
            mapRouteStatus.setText(String.format(Locale.forLanguageTag("pl-PL"),"Spacer w toku · %.2f km · %s kroków",distance/1000.0,fmt(routeSteps)));
            if (mapRouteButton != null) mapRouteButton.setText("Zakończ spacer");
        }
    }

    
    private String uiPathForTab() {
        if ("stats".equals(currentTab)) return "/native-stats";
        if ("map".equals(currentTab)) return "/native-map";
        if ("diary".equals(currentTab)) return "/native-diary";
        if ("more".equals(currentTab)) return "/native-more";
        return "/native-home";
    }

    private void loadCachedUiDocuments() {
        SharedPreferences prefs = StepsStore.prefs(this);
        for (String path : new String[]{"/native-home","/native-stats","/native-map","/native-diary","/native-more"}) {
            try {
                String raw = prefs.getString("ui_document_" + path, "");
                if (!raw.isEmpty()) uiDocuments.put(path, new JSONObject(raw));
            } catch (Exception ignored) { }
        }
    }

    private void loadUiDocuments() {
        if (token == null || token.isEmpty()) return;
        io.execute(() -> {
            Map<String, JSONObject> loaded = new HashMap<>();
            String[] paths = {"/native-home","/native-stats","/native-map","/native-diary","/native-more"};
            for (String path : paths) {
                try {
                    JSONObject response = NativeApi.requestAt(NativeApi.UI_EDITOR_URL,
                            "/v1/ui-editor?path=" + Uri.encode(path), "GET", null, token);
                    JSONObject document = response.optJSONObject("document");
                    if (document != null && document.optJSONObject("elements") != null) loaded.put(path, document);
                } catch (Exception ignored) { }
            }
            runOnUiThread(() -> {
                if (isFinishing() || visualEditor != null) return;
                SharedPreferences.Editor cache = StepsStore.prefs(this).edit();
                for (Map.Entry<String, JSONObject> entry : loaded.entrySet()) {
                    uiDocuments.put(entry.getKey(), entry.getValue());
                    cache.putString("ui_document_" + entry.getKey(), entry.getValue().toString());
                }
                cache.apply();
                if (contentFrame != null) showTab(currentTab);
            });
        });
    }

    private String uiPathForElement(String elementId) {
        if (elementId == null) return uiPathForTab();
        if (elementId.startsWith("home.")) return "/native-home";
        if (elementId.startsWith("stats.")) return "/native-stats";
        if (elementId.startsWith("map.")) return "/native-map";
        if (elementId.startsWith("diary.")) return "/native-diary";
        if (elementId.startsWith("more.")) return "/native-more";
        return uiPathForTab();
    }

    private JSONObject uiConfigFor(String elementId) {
        JSONObject document = uiDocuments.get(uiPathForElement(elementId));
        JSONObject elements = document == null ? null : document.optJSONObject("elements");
        return elements == null ? null : elements.optJSONObject("target:" + elementId);
    }

    private void applyUiDynamicText(TextView view, String elementId) {
        if (view == null) return;
        JSONObject config = uiConfigFor(elementId);
        if (config != null) {
            String format = config.optString("text", "").trim();
            if (!format.isEmpty()) {
                String value = view.getText() == null ? "" : view.getText().toString();
                view.setText(format.contains("{value}") ? format.replace("{value}", value) : format + " " + value);
            }
        }
        applyUi(view, elementId, false);
    }

    private void applyUi(View view, String elementId, boolean allowText) {
        if (view == null) return;
        JSONObject config = uiConfigFor(elementId);
        if (config == null) return;
        if (uiPathForElement(elementId).equals(uiPathForTab())) {
            uiTargetViews.put(elementId, view);
            uiTargetViews.put("target:" + elementId, view);
        }
        try {
            JSONObject safeConfig = new JSONObject(config.toString());
            if (!allowText) safeConfig.remove("text");
            NativeVisualEditor.applyView(view, safeConfig, this);
            String action = config.optString("action", "");
            String targetId = config.optString("targetId", "");
            String href = config.optString("href", "");
            if (("open".equals(action) || "close".equals(action) || "toggle".equals(action)) && !targetId.isEmpty()) {
                view.setOnClickListener(v -> {
                    View target = uiTargetViews.get(targetId);
                    if (target == null) return;
                    boolean hidden = target.getVisibility() != View.VISIBLE;
                    boolean hide = "close".equals(action) || ("toggle".equals(action) && !hidden);
                    JSONObject targetConfig = uiConfigFor(targetId.startsWith("target:") ? targetId.substring(7) : targetId);
                    if (targetConfig != null) {
                        try { targetConfig.put("hidden", hide); } catch (Exception ignored) { }
                    }
                    target.setVisibility(hide ? View.GONE : View.VISIBLE);
                    String animation = config.optString("openAnimation", "fade");
                    if (!hide && !"none".equals(animation)) {
                        target.setAlpha(0f);
                        target.animate().alpha(1f).setDuration("slide-up".equals(animation) ? 240 : 180).start();
                    }
                });
            } else if (!href.isEmpty()) {
                view.setOnClickListener(v -> openEditorHref(href));
            }
        } catch (Exception ignored) { }
    }

    private void openEditorHref(String href) {
        if (href == null || href.trim().isEmpty()) return;
        String value = href.trim();
        if (value.startsWith("/")) {
            if (value.startsWith("/stats")) showTab("stats");
            else if (value.startsWith("/map")) showTab("map");
            else if (value.startsWith("/diary")) showTab("diary");
            else if (value.startsWith("/more") || value.startsWith("/settings")) showTab("more");
            else showTab("home");
        } else {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(value))); }
            catch (Exception error) { toast("Nie można otworzyć tego adresu."); }
        }
    }

    private void openVisualEditor() {
        if (!isAdmin()) { toast("Brak uprawnień administratora."); return; }
        if (visualEditor != null) return;
        visualEditor = new NativeVisualEditor(this, token, saved -> {
            NativeVisualEditor editor = visualEditor;
            visualEditor = null;
            if (editor != null) editor.destroy();
            showTab("more");
            // Reload even when the editor was saved before it was closed.
            loadUiDocuments();
        });
        visualEditor.open();
    }

    private void loadTripsAfterStart() { if (isAdmin()) loadTrips(); }

    private void request(Callable<JSONObject> work, Consumer<JSONObject> success, Consumer<String> failure) {
        io.execute(() -> {
            try {
                JSONObject result = work.call();
                runOnUiThread(() -> success.accept(result));
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Nie udało się połączyć z serwerem." : e.getMessage();
                runOnUiThread(() -> failure.accept(message));
            }
        });
    }

    private void addDivider(LinearLayout parent) {
        View divider = new View(this);
        divider.setBackgroundColor(Color.rgb(42,65,72));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
        lp.topMargin = dp(8); lp.bottomMargin = dp(8);
        parent.addView(divider, lp);
    }

    private LinearLayout card() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(16), dp(16), dp(16));
        box.setBackground(drawable(SURFACE, Color.rgb(39,66,74), 1, 21));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(0);
        returnWithNoop(box, lp);
        return box;
    }

    private void returnWithNoop(View view, LinearLayout.LayoutParams lp) { view.setLayoutParams(lp); }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private TextView addText(LinearLayout parent, String value, int size, int color, boolean bold) {
        TextView t = makeText(value,size,color,bold);
        parent.addView(t, fullWidth());
        return t;
    }

    private TextView makeText(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        t.setIncludeFontPadding(true);
        return t;
    }

    private EditText field(String hint, int inputType) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setTextSize(14);
        e.setTextColor(WHITE);
        e.setHintTextColor(MUTED);
        e.setHint(hint);
        e.setInputType(inputType);
        e.setPadding(dp(14), dp(10), dp(14), dp(10));
        e.setBackground(drawable(Color.rgb(10,26,36), Color.rgb(44,73,81), 1, 13));
        e.setSelection(e.getText().length());
        return e;
    }

    private TextView actionButton(String title, boolean primary) {
        TextView b = makeText(title, 13, primary ? BG : MINT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(12), dp(14), dp(12));
        b.setMinHeight(dp(46));
        b.setBackground(drawable(primary ? TEAL : Color.rgb(24,52,60),
                primary ? TEAL : Color.rgb(57,92,94), 1, 14));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    private void addGap(LinearLayout parent, int height) {
        View gap = new View(this);
        parent.addView(gap, new LinearLayout.LayoutParams(1, dp(height)));
    }

    private LinearLayout.LayoutParams fullWidth() { return new LinearLayout.LayoutParams(-1,-2); }

    private GradientDrawable drawable(int color, int stroke, int strokeWidth, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        if (strokeWidth > 0) d.setStroke(dp(strokeWidth), stroke);
        return d;
    }

    private GradientDrawable drawable(int color, int radius) { return drawable(color,0,0,radius); }

    private int dp(float v) { return (int)(v * getResources().getDisplayMetrics().density + 0.5f); }
    private String fmt(long value) { return numberFormat.format(Math.max(0,value)); }
    private double parseDouble(String value, double fallback) {
        try { return Double.parseDouble(value.trim().replace(',','.')); } catch (Exception e) { return fallback; }
    }

    private String displayDate(String date) {
        try {
            Date d = new SimpleDateFormat("yyyy-MM-dd",Locale.US).parse(date);
            return d == null ? date : new SimpleDateFormat("EEE, dd.MM",Locale.forLanguageTag("pl-PL")).format(d);
        } catch (Exception e) { return date; }
    }

    private String displayIso(String value) {
        if (value == null || value.isEmpty()) return "";
        try {
            SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss",Locale.US);
            Date d = in.parse(value.replace("Z",""));
            if (d == null) return value.length() >= 10 ? value.substring(0,10) : value;
            return new SimpleDateFormat("dd.MM.yyyy",Locale.forLanguageTag("pl-PL")).format(d);
        } catch (Exception e) { return value.length() >= 10 ? value.substring(0,10) : value; }
    }

    private void toast(String message) {
        if (message == null || message.trim().isEmpty()) message = "Wystąpił nieoczekiwany błąd.";
        Toast.makeText(this,message,Toast.LENGTH_LONG).show();
    }

    private void registerStepsReceiver() {
        if (stepsReceiverRegistered) return;
        IntentFilter filter = new IntentFilter(ACTION_STEPS_UPDATED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(stepsReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(stepsReceiver, filter);
        }
        stepsReceiverRegistered = true;
    }

    private void unregisterStepsReceiver() {
        if (!stepsReceiverRegistered) return;
        try { unregisterReceiver(stepsReceiver); } catch (Exception ignored) { }
        stepsReceiverRegistered = false;
    }

    private void applySafeInsets(View content) {
        if (Build.VERSION.SDK_INT < 30) return;
        final int left = content.getPaddingLeft();
        final int top = content.getPaddingTop();
        final int right = content.getPaddingRight();
        final int bottom = content.getPaddingBottom();
        content.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(
                    left,
                    Math.max(top, safe.top),
                    right,
                    Math.max(bottom, safe.bottom)
            );
            return insets;
        });
        // The listener must be requested after setContentView() attaches the root to the window.
        content.post(content::requestApplyInsets);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode,permissions,results);
        if (requestCode == REQ_ACTIVITY) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startStepCounter();
            else toast("Bez uprawnienia do aktywności krokomierz nie może działać.");
        } else if (requestCode == REQ_LOCATION) {
            boolean granted = false;
            for (int result : results) if (result == PackageManager.PERMISSION_GRANTED) granted = true;
            if (granted) {
                loadLastLocation();
                if (pendingRouteStart) { pendingRouteStart = false; beginRoute(); }
                if (pendingShowLocation) { pendingShowLocation = false; showCurrentLocation(); }
            } else toast("Dostęp do lokalizacji nie został przyznany.");
        } else if (requestCode == REQ_NOTIFICATIONS) {
            // Foreground service remains active; the system may show its mandatory service chip.
        }
    }

    @Override protected void onResume() {
        super.onResume();
        registerStepsReceiver();
        if (mapView != null) mapView.onResume();
        if (token != null && !token.isEmpty()) {
            startStepCounter();
            refreshLiveMetrics();
            if ("map".equals(currentTab) && checkLocationPermission()) loadLastLocation();
        }
    }

    @Override protected void onPause() {
        unregisterStepsReceiver();
        if (mapView != null) mapView.onPause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (visualEditor != null) visualEditor.destroy();
        unregisterStepsReceiver();
        handler.removeCallbacks(liveUpdater);
        try { if (locationManager != null && locationUpdatesActive) locationManager.removeUpdates(this); } catch (Exception ignored) { }
        if (mapView != null) mapView.onDetach();
        io.shutdown();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (visualEditor != null && visualEditor.onActivityResult(requestCode, resultCode, data)) return;
    }

    @Override public void onBackPressed() {
        if (visualEditor != null) {
            visualEditor.onBackPressed();
            return;
        }
        if (!"home".equals(currentTab) && contentFrame != null) showTab("home");
        else super.onBackPressed();
    }

    private class StepBarChart extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(3);
        StepBarChart(Context c) { super(c); setLayerType(View.LAYER_TYPE_SOFTWARE,null); }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            super.onDraw(canvas);
            float width = getWidth(), height = getHeight();
            int left = dp(8), right = dp(8), top = dp(8), bottom = dp(25);
            float chartHeight = height - top - bottom;
            JSONArray h = activitySnapshot.optJSONArray("history");
            long[] values = new long[7];
            long max = 1;
            for (int day=0;day<7;day++) {
                Calendar cal = Calendar.getInstance();
                cal.add(Calendar.DAY_OF_YEAR, -(6-day));
                String key = new SimpleDateFormat("yyyy-MM-dd",Locale.US).format(cal.getTime());
                values[day] = StepsStore.stepsForDate(thisMain(), new SimpleDateFormat("yyyyMMdd",Locale.US).format(cal.getTime()));
                if (h != null) {
                    for (int i=0;i<h.length();i++) {
                        JSONObject item = h.optJSONObject(i);
                        if (item != null && key.equals(item.optString("activity_date"))) values[day] = Math.max(values[day],item.optLong("steps"));
                    }
                }
                max = Math.max(max,values[day]);
            }
            float gap = dp(9);
            float barWidth = (width-left-right-gap*6)/7f;
            for (int i=0;i<7;i++) {
                float barH = chartHeight * values[i] / max;
                float x = left + i*(barWidth+gap);
                float y = top + chartHeight - barH;
                paint.setColor(Color.rgb(38,67,73));
                canvas.drawRoundRect(x,top+chartHeight-barH, x+barWidth,top+chartHeight,dp(6),dp(6),paint);
                paint.setColor(TEAL);
                canvas.drawRoundRect(x,y,x+barWidth,top+chartHeight,dp(6),dp(6),paint);
                paint.setColor(MUTED);
                paint.setTextSize(dp(9));
                String day = new SimpleDateFormat("EE",Locale.forLanguageTag("pl-PL")).format(dayDate(i));
                canvas.drawText(day,x+(barWidth-paint.measureText(day))/2f,height-dp(5),paint);
            }
        }
        private Date dayDate(int day) { Calendar c=Calendar.getInstance();c.add(Calendar.DAY_OF_YEAR,-(6-day));return c.getTime(); }
        private Context thisMain() { return MainActivity.this; }
    }
}
