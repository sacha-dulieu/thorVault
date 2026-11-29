package uk.snetwork.thorvault;

import android.content.Context;
import android.app.ActivityOptions;
import android.app.Presentation;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.view.View;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.content.Intent;
import android.content.UriPermission;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.provider.Settings;
import androidx.core.content.FileProvider;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.DocumentsContract;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.documentfile.provider.DocumentFile;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewClientCompat;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import android.webkit.MimeTypeMap;
import java.lang.ref.WeakReference;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends ComponentActivity {
  private static final long MAX_FILE = 16L * 1024L * 1024L;
  private static final long MAX_SCAN_FINGERPRINT_BYTES = 256L * 1024L * 1024L;
  private static final long MAX_SCAN_HASH_FILE_BYTES = 4L * 1024L * 1024L;
  private static final int MAX_SCAN_DEPTH = 24;
  private static final int MAX_SCAN_VISITS = 50000;
  private static final int MAX_SCAN_RESULTS = 1000;
  private static final String APP_VERSION_NAME = BuildConfig.VERSION_NAME;
  private static final String APP_UPDATE_API = "https://api.github.com/repos/sacha-dulieu/thorVault/releases?per_page=100";
  private static final String WEB_UPDATE_RELEASE_API = "https://api.github.com/repos/sacha-dulieu/thorVault/releases/tags/web-latest";
  private static final long MAX_UPDATE_APK_BYTES = 250L * 1024L * 1024L;
  private static final long MAX_WEB_UPDATE_BYTES = 32L * 1024L * 1024L;
  private static final long MAX_WEB_UPDATE_EXPANDED_BYTES = 48L * 1024L * 1024L;
  private static final String PREF_DUAL_SCREEN_ENABLED = "dual_screen_enabled";
  private static final String PREF_DISPLAY_STATUS = "dual_screen_status";
  private static final String PREF_LAST_SECONDARY_JSON = "dual_screen_last_pokemon_json";
  private static final String EXTRA_ROLE_SWAP_LAUNCH = "thorvault_role_swap_launch";
  private static final String EXTRA_EXPECTED_DISPLAY_ID = "thorvault_expected_display_id";
  private static final String EXTRA_PREVIOUS_DISPLAY_ID = "thorvault_previous_display_id";
  private static volatile WeakReference<MainActivity> activeMainActivity = new WeakReference<>(null);

  private static final class ScanStats {
    int visited = 0;
    int ignored = 0;
    int maxDepth = 0;
  }

  private static final class ScanRun {
    String requestId = "";
    AtomicBoolean cancelled;
    final List<JSONObject> games = new ArrayList<>();
    final List<String> selectedUris = new ArrayList<>();
    final List<String> scannedUris = new ArrayList<>();
    final List<String> completedUris = new ArrayList<>();
    final List<String> failedUris = new ArrayList<>();
    final List<String> partialUris = new ArrayList<>();
    final List<JSONObject> errors = new ArrayList<>();
    int totalVisited = 0;
    int totalIgnored = 0;
    int maxDepth = 0;
    int locationIndex = 0;
    int locationCount = 0;
    String currentLocation = "";
    long fingerprintBytes = 0;
    long lastProgressAt = 0;
    int lastProgressVisits = 0;
    boolean scanLimitReached = false;
    ScanRun() {}
    ScanRun(String requestId, AtomicBoolean cancelled) {
      this.requestId = requestId == null ? "" : requestId;
      this.cancelled = cancelled;
    }
  }

  private static final class BackupRecord {
    final String name;
    final String uri;
    final String sha256;
    BackupRecord(String name, String uri, String sha256) {
      this.name = name;
      this.uri = uri;
      this.sha256 = sha256;
    }
  }

  private WebView webView;
  private PokemonDetailsPresentation pokemonDetailsPresentation;
  private MainActivity swapSourceActivity;
  private boolean roleSwapLaunchHandled = false;
  private boolean roleSwapCompletionScheduled = false;
  // The old main Activity must not close the newly-created details Activity
  // while a screen-role swap is handing control to a new MainActivity instance.
  private volatile boolean preserveSecondaryScreensForRoleSwap = false;
  private SharedPreferences prefs;
  private ActivityResultLauncher<Uri> folderPicker;
  private ActivityResultLauncher<String[]> vaultJsonImportPicker;
  private ActivityResultLauncher<String> vaultJsonExportPicker;
  private ActivityResultLauncher<Intent> installPermissionLauncher;
  private volatile String pendingVaultJsonImportRequestId = "";
  private volatile String pendingVaultJsonExportRequestId = "";
  private volatile String pendingVaultJsonExportContent = "";
  private volatile File pendingApkInstallFile;
  private volatile String pendingApkInstallRequestId = "";
  private final Map<String, AtomicBoolean> activeScans = new ConcurrentHashMap<>();

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    boolean isRoleSwapLaunch = getIntent().getBooleanExtra(EXTRA_ROLE_SWAP_LAUNCH, false);
    MainActivity previousMain = activeMainActivity == null ? null : activeMainActivity.get();
    if (isRoleSwapLaunch && previousMain != this) swapSourceActivity = previousMain;
    activeMainActivity = new WeakReference<>(this);
    prefs = getSharedPreferences(VaultSyncWorker.PREFS, Context.MODE_PRIVATE);
    vaultJsonImportPicker = registerForActivityResult(
        new ActivityResultContracts.OpenDocument(),
        uri -> {
          String requestId = pendingVaultJsonImportRequestId;
          pendingVaultJsonImportRequestId = "";
          if (uri == null) {
            JSONObject result = updateResult(false, "JSON import was cancelled.");
            putUpdateField(result, "cancelled", true);
            notifyUpdatePage("window.thorVaultNativeVaultImportResult", requestId, result);
            return;
          }
          try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Android could not open the selected JSON file.");
            byte[] bytes = readLimited(input, 16L * 1024L * 1024L);
            String json = new String(bytes, StandardCharsets.UTF_8);
            JSONObject result = updateResult(true, "JSON backup loaded.");
            putUpdateField(result, "json", json);
            notifyUpdatePage("window.thorVaultNativeVaultImportResult", requestId, result);
          } catch (Exception error) {
            notifyUpdatePage("window.thorVaultNativeVaultImportResult", requestId,
                updateResult(false, error.getMessage() == null ? "Could not read the selected JSON backup." : error.getMessage()));
          }
        }
    );
    vaultJsonExportPicker = registerForActivityResult(
        new ActivityResultContracts.CreateDocument("application/json"),
        uri -> {
          String requestId = pendingVaultJsonExportRequestId;
          String content = pendingVaultJsonExportContent;
          pendingVaultJsonExportRequestId = "";
          pendingVaultJsonExportContent = "";
          if (uri == null) {
            JSONObject result = updateResult(false, "JSON export was cancelled.");
            putUpdateField(result, "cancelled", true);
            notifyUpdatePage("window.thorVaultNativeVaultExportResult", requestId, result);
            return;
          }
          try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
            if (output == null) throw new IOException("Android could not create the selected JSON file.");
            output.write(content.getBytes(StandardCharsets.UTF_8));
            output.flush();
            notifyUpdatePage("window.thorVaultNativeVaultExportResult", requestId,
                updateResult(true, "ThorVault JSON backup saved."));
          } catch (Exception error) {
            notifyUpdatePage("window.thorVaultNativeVaultExportResult", requestId,
                updateResult(false, error.getMessage() == null ? "Could not save the JSON backup." : error.getMessage()));
          }
        }
    );
    if (!prefs.contains(PREF_DUAL_SCREEN_ENABLED)) {
      prefs.edit().putBoolean(PREF_DUAL_SCREEN_ENABLED, true).apply();
    }
    folderPicker = registerForActivityResult(
        new ActivityResultContracts.OpenDocumentTree(),
        uri -> {
          if (uri == null) {
            prefs.edit()
                .putString("game_tree_status", "cancelled")
                .putString("game_tree_error", "Folder selection was cancelled.")
                .commit();
            notifyFolderChanged();
            return;
          }
          persistSelectedTree(uri);
        }
    );
    installPermissionLauncher = registerForActivityResult(
        new ActivityResultContracts.StartActivityForResult(), result -> {
          File pending = pendingApkInstallFile;
          if (pending == null) return;
          String requestId = pendingApkInstallRequestId;
          if (getPackageManager().canRequestPackageInstalls()) {
            boolean opened = launchApkInstaller(pending);
            notifyUpdatePage("window.thorVaultNativeAppUpdateResult", requestId,
                putUpdateField(updateResult(opened, opened
                    ? "Android's installer has opened. Confirm the update there."
                    : "Android's installer could not be opened. Check the app's update status and try again."),
                    "operation", "install"));
          } else {
            pendingApkInstallFile = null;
            pendingApkInstallRequestId = "";
            notifyUpdatePage("window.thorVaultNativeAppUpdateResult", requestId,
                putUpdateField(updateResult(false,
                    "Install permission was not granted. Enable Allow from this source in Android settings and try again."),
                    "operation", "install"));
          }
        }
    );
    if (!prefs.contains("device_id")) {
      prefs.edit().putString("device_id", UUID.randomUUID().toString()).apply();
    }

    webView = new WebView(this);
    webView.setBackgroundColor(Color.rgb(7, 17, 31));
    webView.setDefaultFocusHighlightEnabled(false);
    setContentView(webView);

    WebSettings settings = webView.getSettings();
    settings.setJavaScriptEnabled(true);
    settings.setDomStorageEnabled(true);
    settings.setDatabaseEnabled(true);
    settings.setAllowFileAccess(false);
    settings.setAllowContentAccess(false);
    settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
    settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
    settings.setUserAgentString(
        settings.getUserAgentString() + " ThorVaultAndroid/" + APP_VERSION_NAME
    );
    int installedVersionCode = currentVersionCode();
    int previousNativeVersion = prefs.getInt("native_app_version_code", 0);
    if (previousNativeVersion != 0 && previousNativeVersion != installedVersionCode) {
      // Native changes can alter the bridge contract. Clear separately delivered web
      // overrides on an APK upgrade; the new APK's bundled UI is the safe baseline.
      deleteRecursively(new File(getFilesDir(), "web-updates"));
      prefs.edit().remove("web_asset_version").remove("web_asset_app_version_code").apply();
    }
    String webAssetVersion = prefs.getString("web_asset_version", "");
    if (webAssetVersion.isEmpty() || "0.12.28".equals(webAssetVersion)) {
      prefs.edit().putString("web_asset_version", "bundled-" + APP_VERSION_NAME).apply();
    }
    prefs.edit().putInt("native_app_version_code", installedVersionCode).apply();
    webView.clearCache(true);
    webView.clearHistory();

    WebViewAssetLoader.PathHandler bundledAssets = new WebViewAssetLoader.AssetsPathHandler(this);
    WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", requestPath -> {
          WebResourceResponse updated = serveWebUpdateAsset(requestPath);
          return updated != null ? updated : bundledAssets.handle(requestPath);
        })
        .build();
    webView.setWebChromeClient(new WebChromeClient());
    webView.setWebViewClient(new WebViewClientCompat() {
      @Override public WebResourceResponse shouldInterceptRequest(
          WebView view, WebResourceRequest request) {
        return loader.shouldInterceptRequest(request.getUrl());
      }

      @Override public void onPageFinished(WebView view, String url) {
        super.onPageFinished(view, url);
        view.evaluateJavascript(
            "window.__THORVAULT_ANDROID__=true;" +
            "window.isAndroidShell=true;" +
            "document.body.classList.add('android-shell','thorvault-native');" +
            "if(window.initializeThorVaultAndroid){window.initializeThorVaultAndroid();}",
            null
        );
      }
    });
    webView.addJavascriptInterface(new Bridge(), "ThorVaultNative");
    webView.loadUrl(buildAppAssetUrl());
  }

  @Override protected void onDestroy() {
    if (pokemonDetailsPresentation != null) {
      try { pokemonDetailsPresentation.dismiss(); } catch (Exception ignored) {}
      pokemonDetailsPresentation = null;
    }
    if (webView != null) {
      webView.removeJavascriptInterface("ThorVaultNative");
      webView.destroy();
      webView = null;
    }
    if (activeMainActivity != null && activeMainActivity.get() == this) {
      if (isFinishing() && !preserveSecondaryScreensForRoleSwap) {
        closeSecondaryScreens();
      }
      activeMainActivity = new WeakReference<>(swapSourceActivity != null && !swapSourceActivity.isFinishing() ? swapSourceActivity : null);
    }
    super.onDestroy();
  }

  /**
   * A secondary-display Activity is launched in a separate task, so finishing
   * or backgrounding the main task does not automatically remove that window.
   * Close both supported secondary-display implementations once ThorVault is
   * no longer visible. onStop is used instead of onPause because multi-display
   * Android may pause one Activity while keeping it visible on its own display.
   */
  @Override protected void onStop() {
    super.onStop();
    if (!preserveSecondaryScreensForRoleSwap && !isChangingConfigurations()) {
      closeSecondaryScreens();
    }
  }

  @Override protected void onPostResume() {
    super.onPostResume();
    if (!roleSwapCompletionScheduled && getIntent().getBooleanExtra(EXTRA_ROLE_SWAP_LAUNCH, false)) {
      roleSwapCompletionScheduled = true;
      getWindow().getDecorView().postDelayed(this::completeRoleSwapLaunch, 350);
    }
  }

  private int currentDisplayId() {
    if (Build.VERSION.SDK_INT < 30) return Display.DEFAULT_DISPLAY;
    try {
      Display current = getDisplay();
      return current == null ? Display.DEFAULT_DISPLAY : current.getDisplayId();
    } catch (Exception ignored) {
      return Display.DEFAULT_DISPLAY;
    }
  }

  private Display findDisplayById(int displayId) {
    DisplayManager manager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
    if (manager == null) return null;
    for (Display display : manager.getDisplays()) {
      if (display != null && display.getDisplayId() == displayId) return display;
    }
    return null;
  }

  private Display findOtherDisplay() {
    DisplayManager manager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
    if (manager == null) return null;
    int ownId = currentDisplayId();
    Display[] displays = manager.getDisplays();
    java.util.Arrays.sort(displays, Comparator.comparingInt(Display::getDisplayId));
    // Prefer a display explicitly categorized for presentations, but also inspect
    // every non-current logical display because some dual-screen firmware omits
    // its built-in panel from DISPLAY_CATEGORY_PRESENTATION.
    for (Display display : manager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
      if (display != null && display.getDisplayId() != ownId) return display;
    }
    for (Display display : displays) {
      if (display != null && display.getDisplayId() != ownId) return display;
    }
    return null;
  }

  private JSONArray getAvailableDisplaysJson() {
    JSONArray list = new JSONArray();
    DisplayManager manager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
    if (manager == null) return list;
    Display[] displays = manager.getDisplays();
    java.util.Arrays.sort(displays, Comparator.comparingInt(Display::getDisplayId));
    for (Display display : displays) {
      if (display == null) continue;
      try {
        JSONObject item = new JSONObject();
        item.put("id", display.getDisplayId());
        item.put("name", display.getName() == null ? "Display" : display.getName());
        item.put("state", display.getState());
        item.put("rotation", display.getRotation());
        item.put("isCurrent", display.getDisplayId() == currentDisplayId());
        list.put(item);
      } catch (Exception ignored) {}
    }
    return list;
  }

  private String dualScreenStatusJson(String message) {
    try {
      JSONObject result = new JSONObject();
      Display other = findOtherDisplay();
      result.put("ok", other != null);
      result.put("enabled", prefs != null && prefs.getBoolean(PREF_DUAL_SCREEN_ENABLED, true));
      result.put("currentDisplayId", currentDisplayId());
      result.put("secondaryDisplayId", other == null ? JSONObject.NULL : other.getDisplayId());
      result.put("secondaryActivityDisplayId", SecondaryScreenActivity.getActiveDisplayId());
      result.put("presentationVisible", pokemonDetailsPresentation != null);
      result.put("displays", getAvailableDisplaysJson());
      String status = message;
      if (status == null || status.isEmpty()) status = prefs == null ? "" : prefs.getString(PREF_DISPLAY_STATUS, "");
      result.put("message", status == null ? "" : status);
      return result.toString();
    } catch (Exception error) {
      return "{\"ok\":false,\"enabled\":false,\"message\":\"Could not read display status.\"}";
    }
  }

  private void saveDisplayStatus(String message) {
    if (prefs != null) prefs.edit().putString(PREF_DISPLAY_STATUS, message == null ? "" : message).apply();
  }

  private boolean showFallbackPresentation(int displayId, JSONObject data) {
    final AtomicBoolean success = new AtomicBoolean(false);
    final CountDownLatch finished = new CountDownLatch(1);
    Runnable show = () -> {
      try {
        Display display = findDisplayById(displayId);
        if (display == null || display.getDisplayId() == currentDisplayId()) {
          saveDisplayStatus("No separate display is available for the Pokémon details panel.");
          return;
        }
        if (pokemonDetailsPresentation == null ||
            pokemonDetailsPresentation.getDisplay().getDisplayId() != display.getDisplayId()) {
          if (pokemonDetailsPresentation != null) {
            try { pokemonDetailsPresentation.dismiss(); } catch (Exception ignored) {}
          }
          pokemonDetailsPresentation = new PokemonDetailsPresentation(MainActivity.this, display);
          pokemonDetailsPresentation.show();
        }
        if (data == null || data.length() == 0) pokemonDetailsPresentation.showWaitingForPokemon();
        else pokemonDetailsPresentation.updatePokemon(data);
        success.set(true);
        saveDisplayStatus("Dual-screen mode is using Android Presentation on display " + displayId + ".");
      } catch (Exception error) {
        android.util.Log.w("ThorVault", "Could not show a presentation on display " + displayId, error);
        saveDisplayStatus("Android rejected the secondary display: " + error.getClass().getSimpleName() +
            (error.getMessage() == null ? "" : " — " + error.getMessage()));
        if (pokemonDetailsPresentation != null) {
          try { pokemonDetailsPresentation.dismiss(); } catch (Exception ignored) {}
          pokemonDetailsPresentation = null;
        }
      } finally {
        finished.countDown();
      }
    };
    if (Looper.myLooper() == Looper.getMainLooper()) show.run();
    else runOnUiThread(show);
    try { finished.await(1800, TimeUnit.MILLISECONDS); }
    catch (InterruptedException error) { Thread.currentThread().interrupt(); }
    return success.get();
  }

  private boolean openSecondaryScreenOnDisplay(int displayId, String json) {
    if (SecondaryScreenActivity.isActiveOn(displayId)) {
      SecondaryScreenActivity.updateActiveOnDisplay(displayId, json);
      if (pokemonDetailsPresentation != null) {
        try { pokemonDetailsPresentation.dismiss(); } catch (Exception ignored) {}
        pokemonDetailsPresentation = null;
      }
      saveDisplayStatus("Dual-screen mode active. ThorVault is on display " + currentDisplayId() +
          "; Pokémon details are on display " + displayId + ".");
      return true;
    }

    final CountDownLatch ready = SecondaryScreenActivity.prepareLaunch(displayId);
    Runnable launch = () -> {
      try {
        Display display = findDisplayById(displayId);
        if (display == null || display.getDisplayId() == currentDisplayId()) {
          SecondaryScreenActivity.reportLaunchResult(displayId, false, "The target display is no longer available.");
          return;
        }
        Intent intent = new Intent(MainActivity.this, SecondaryScreenActivity.class);
        intent.putExtra(EXTRA_EXPECTED_DISPLAY_ID, displayId);
        intent.putExtra(SecondaryScreenActivity.EXTRA_POKEMON_JSON, json == null ? "{}" : json);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
        ActivityOptions options = ActivityOptions.makeBasic();
        options.setLaunchDisplayId(displayId);
        startActivity(intent, options.toBundle());
      } catch (Exception error) {
        SecondaryScreenActivity.reportLaunchResult(displayId, false,
            "Could not launch the secondary screen: " + error.getClass().getSimpleName() +
            (error.getMessage() == null ? "" : " — " + error.getMessage()));
      }
    };
    if (Looper.myLooper() == Looper.getMainLooper()) {
      launch.run();
      // onResume must run on the main thread; do not block it. The status screen
      // is refreshed by the caller after this transition.
      saveDisplayStatus("Opening ThorVault on secondary display " + displayId + "…");
      return true;
    }
    runOnUiThread(launch);
    try { ready.await(2200, TimeUnit.MILLISECONDS); }
    catch (InterruptedException error) { Thread.currentThread().interrupt(); }
    boolean success = SecondaryScreenActivity.wasLastLaunchSuccessful(displayId) &&
        SecondaryScreenActivity.isActiveOn(displayId);
    if (success) {
      if (pokemonDetailsPresentation != null) {
        runOnUiThread(() -> {
          if (pokemonDetailsPresentation != null) {
            try { pokemonDetailsPresentation.dismiss(); } catch (Exception ignored) {}
            pokemonDetailsPresentation = null;
          }
        });
      }
      saveDisplayStatus("Dual-screen mode active. ThorVault is on display " + currentDisplayId() +
          "; Pokémon details are on display " + displayId + ".");
    }
    return success;
  }

  private boolean updateBottomScreenPokemon(String json) {
    if (prefs != null && !prefs.getBoolean(PREF_DUAL_SCREEN_ENABLED, true)) return false;
    final JSONObject data;
    try {
      data = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
    } catch (Exception error) {
      saveDisplayStatus("The selected Pokémon details could not be parsed.");
      return false;
    }
    prefs.edit().putString(PREF_LAST_SECONDARY_JSON, data.toString()).apply();
    Display display = findOtherDisplay();
    if (display == null) {
      saveDisplayStatus("Dual-screen mode is enabled, but Android reports only one available display. Check the AYN display settings or firmware.");
      return false;
    }
    int targetId = display.getDisplayId();
    if (openSecondaryScreenOnDisplay(targetId, data.toString())) return true;
    return showFallbackPresentation(targetId, data);
  }

  private void closeSecondaryScreens() {
    Runnable close = () -> {
      SecondaryScreenActivity.closeActive();
      if (pokemonDetailsPresentation != null) {
        try { pokemonDetailsPresentation.dismiss(); } catch (Exception ignored) {}
        pokemonDetailsPresentation = null;
      }
    };
    if (Looper.myLooper() == Looper.getMainLooper()) close.run();
    else {
      CountDownLatch finished = new CountDownLatch(1);
      runOnUiThread(() -> { try { close.run(); } finally { finished.countDown(); } });
      try { finished.await(1200, TimeUnit.MILLISECONDS); }
      catch (InterruptedException error) { Thread.currentThread().interrupt(); }
    }
  }

  private void completeRoleSwapLaunch() {
    if (roleSwapLaunchHandled || !getIntent().getBooleanExtra(EXTRA_ROLE_SWAP_LAUNCH, false)) return;
    roleSwapLaunchHandled = true;
    int expectedDisplayId = getIntent().getIntExtra(EXTRA_EXPECTED_DISPLAY_ID, Display.INVALID_DISPLAY);
    int actualDisplayId = currentDisplayId();
    if (expectedDisplayId != Display.INVALID_DISPLAY && actualDisplayId != expectedDisplayId) {
      saveDisplayStatus("Android did not move ThorVault to the requested display. The existing screen was kept active.");
      if (swapSourceActivity != null && !swapSourceActivity.isFinishing()) {
        swapSourceActivity.preserveSecondaryScreensForRoleSwap = false;
        activeMainActivity = new WeakReference<>(swapSourceActivity);
      }
      finish();
      return;
    }
    if (swapSourceActivity == null || swapSourceActivity == this || swapSourceActivity.isFinishing()) {
      saveDisplayStatus("ThorVault opened on display " + actualDisplayId + ".");
      return;
    }

    int previousDisplayId = getIntent().getIntExtra(EXTRA_PREVIOUS_DISPLAY_ID, swapSourceActivity.currentDisplayId());
    String lastJson = prefs.getString(PREF_LAST_SECONDARY_JSON, "{}");
    // The former secondary panel is now the main interaction screen. Close its
    // stale details activity, then move the details activity to the former main
    // display before finishing the old MainActivity.
    SecondaryScreenActivity.closeIfActiveOn(actualDisplayId);
    boolean started = openSecondaryScreenOnDisplay(previousDisplayId, lastJson);
    if (!started) {
      JSONObject data;
      try { data = new JSONObject(lastJson); } catch (Exception ignored) { data = new JSONObject(); }
      showFallbackPresentation(previousDisplayId, data);
    }
    swapSourceActivity.preserveSecondaryScreensForRoleSwap = true;
    swapSourceActivity.finish();
    saveDisplayStatus("Screen roles swapped. ThorVault is on display " + actualDisplayId +
        "; Pokémon details are on display " + previousDisplayId + ".");
    if (started) {
      getWindow().getDecorView().postDelayed(() -> {
        if (!SecondaryScreenActivity.isActiveOn(previousDisplayId) && pokemonDetailsPresentation == null) {
          JSONObject data;
          try { data = new JSONObject(prefs.getString(PREF_LAST_SECONDARY_JSON, "{}")); }
          catch (Exception ignored) { data = new JSONObject(); }
          showFallbackPresentation(previousDisplayId, data);
        }
      }, 1800);
    }
  }

  private final class PokemonDetailsPresentation extends Presentation {
    private final TextView title;
    private final TextView subtitle;
    private final TextView facts;
    private final TextView moves;

    PokemonDetailsPresentation(Context context, Display display) {
      super(context, display);
      LinearLayout root = new LinearLayout(getContext());
      root.setOrientation(LinearLayout.VERTICAL);
      root.setGravity(Gravity.CENTER_VERTICAL);
      root.setPadding(28, 24, 28, 24);
      root.setBackgroundColor(Color.rgb(8, 12, 24));

      TextView brand = new TextView(getContext());
      brand.setText("THORVAULT  ·  POKÉMON DETAILS");
      brand.setTextColor(Color.rgb(72, 223, 177));
      brand.setTextSize(12);
      brand.setLetterSpacing(0.08f);
      brand.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
      root.addView(brand, new LinearLayout.LayoutParams(-1, -2));

      LinearLayout card = new LinearLayout(getContext());
      card.setOrientation(LinearLayout.VERTICAL);
      card.setPadding(22, 20, 22, 20);
      GradientDrawable shape = new GradientDrawable();
      shape.setColor(Color.rgb(17, 24, 44));
      shape.setCornerRadius(24f);
      shape.setStroke(1, Color.rgb(43, 54, 85));
      card.setBackground(shape);
      LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
      cardParams.topMargin = 14;
      root.addView(card, cardParams);

      title = new TextView(getContext());
      title.setTextColor(Color.WHITE);
      title.setTextSize(28);
      title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
      card.addView(title, new LinearLayout.LayoutParams(-1, -2));

      subtitle = new TextView(getContext());
      subtitle.setTextColor(Color.rgb(72, 223, 177));
      subtitle.setTextSize(17);
      LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
      subParams.topMargin = 4;
      card.addView(subtitle, subParams);

      facts = new TextView(getContext());
      facts.setTextColor(Color.rgb(218, 225, 245));
      facts.setTextSize(16);
      facts.setLineSpacing(5f, 1f);
      LinearLayout.LayoutParams factsParams = new LinearLayout.LayoutParams(-1, -2);
      factsParams.topMargin = 18;
      card.addView(facts, factsParams);

      moves = new TextView(getContext());
      moves.setTextColor(Color.rgb(158, 169, 198));
      moves.setTextSize(14);
      moves.setLineSpacing(4f, 1f);
      LinearLayout.LayoutParams movesParams = new LinearLayout.LayoutParams(-1, -2);
      movesParams.topMargin = 14;
      card.addView(moves, movesParams);

      TextView hint = new TextView(getContext());
      hint.setText("Select another Pokémon on the main screen to update this panel.");
      hint.setTextColor(Color.rgb(120, 133, 163));
      hint.setTextSize(12);
      LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-1, -2);
      hintParams.topMargin = 18;
      root.addView(hint, hintParams);
      setContentView(root);
    }

    void showWaitingForPokemon() {
      title.setText("Select a Pokémon");
      subtitle.setText("Dual-screen mode active");
      facts.setText("Choose a Pokémon on the main screen to see its details here.\n\nThis panel should stay on the other screen while you browse boxes.");
      moves.setText("Pokémon details will appear here.");
    }

    void updatePokemon(JSONObject data) {
      String name = data.optString("nickname", "");
      if (name.isEmpty() || "null".equals(name)) name = data.optString("species", "Pokémon");
      title.setText(name);
      String species = data.optString("species", "Pokémon");
      String level = data.optString("level", "?");
      String gender = data.optString("gender", "Unknown");
      String shiny = data.optBoolean("shiny", false) ? "Shiny" : "Normal";
      subtitle.setText(species + "   ·   Lv. " + level + "   ·   " + shiny);
      StringBuilder lines = new StringBuilder();
      addFact(lines, "Nature", data.optString("nature", "Unknown"));
      addFact(lines, "Ability", data.optString("abilityName", data.optString("abilityId", "Unknown")));
      addFact(lines, "Held item", data.optString("heldItemName", data.optString("heldItemId", "None")));
      addFact(lines, "Gender", gender);
      addFact(lines, "Origin", data.optString("originGame", "Unknown"));
      addFact(lines, "Trainer", data.optString("originalTrainer", "Unknown"));
      addFact(lines, "Location", "Box " + data.optInt("box", 1) + " · Slot " + (data.optInt("slot", 0) + 1));
      facts.setText(lines.toString());
      JSONArray moveArray = data.optJSONArray("moveNames");
      if (moveArray == null) moveArray = data.optJSONArray("moves");
      StringBuilder moveText = new StringBuilder("MOVES\n");
      if (moveArray != null) {
        for (int i = 0; i < moveArray.length(); i++) {
          String move = moveArray.optString(i, "");
          if (!move.isEmpty() && !"0".equals(move) && !"null".equals(move)) {
            if (moveText.length() > 6) moveText.append("  ·  ");
            moveText.append(move);
          }
        }
      }
      if (moveText.length() <= 6) moveText.append("No move data available");
      moves.setText(moveText.toString());
    }

    private void addFact(StringBuilder target, String label, String value) {
      if (value == null || value.isEmpty() || "null".equals(value)) value = "Unknown";
      if (target.length() > 0) target.append("\n");
      target.append(label).append("   ").append(value);
    }
  }

  @Override public boolean dispatchKeyEvent(KeyEvent event) {
    if (event != null && event.getAction() == KeyEvent.ACTION_DOWN && webView != null) {
      int code = event.getKeyCode();
      if (code == KeyEvent.KEYCODE_BUTTON_L1 || code == KeyEvent.KEYCODE_BUTTON_R1) {
        // One tab change per shoulder press; holding a shoulder must not spin through tabs.
        if (event.getRepeatCount() == 0) {
          String direction = code == KeyEvent.KEYCODE_BUTTON_L1 ? "previous" : "next";
          webView.evaluateJavascript(
              "if(window.thorVaultHandleShoulderTab){window.thorVaultHandleShoulderTab(" +
              JSONObject.quote(direction) + ");}", null
          );
        }
        return true;
      }
      if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN ||
          code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
        String direction = code == KeyEvent.KEYCODE_DPAD_UP ? "up" :
            (code == KeyEvent.KEYCODE_DPAD_DOWN ? "down" :
            (code == KeyEvent.KEYCODE_DPAD_LEFT ? "left" : "right"));
        webView.evaluateJavascript(
            "if(window.thorVaultMoveControllerFocus){window.thorVaultMoveControllerFocus(" +
            JSONObject.quote(direction) + ");}", null
        );
        return true;
      }
      if (code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_DPAD_CENTER) {
        webView.evaluateJavascript(
            "if(window.thorVaultControllerActivate){window.thorVaultControllerActivate();}", null
        );
        return true;
      }
      if (code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_ESCAPE) {
        webView.evaluateJavascript(
            "if(window.thorVaultControllerBack){window.thorVaultControllerBack();}", null
        );
        return true;
      }
    }
    return super.dispatchKeyEvent(event);
  }

  private long lastAnalogMoveAt = 0;
  private String lastAnalogDirection = "";

  @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
    if (event != null && webView != null &&
        (event.getAction() == MotionEvent.ACTION_MOVE) &&
        (event.getSource() & android.view.InputDevice.SOURCE_CLASS_JOYSTICK) != 0) {
      float hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X);
      float hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
      float leftX = event.getAxisValue(MotionEvent.AXIS_X);
      float leftY = event.getAxisValue(MotionEvent.AXIS_Y);
      float rightX = event.getAxisValue(MotionEvent.AXIS_RX);
      float rightY = event.getAxisValue(MotionEvent.AXIS_RY);
      if (Math.abs(rightX) < 0.35f && Math.abs(rightY) < 0.35f) {
        rightX = event.getAxisValue(MotionEvent.AXIS_Z);
        rightY = event.getAxisValue(MotionEvent.AXIS_RZ);
      }
      float x;
      float y;
      if (Math.abs(hatX) > 0.35f || Math.abs(hatY) > 0.35f) {
        x = hatX; y = hatY;
      } else if (Math.abs(leftX) > 0.35f || Math.abs(leftY) > 0.35f) {
        x = leftX; y = leftY;
      } else {
        // Some controllers expose the right stick on RX/RY, others on Z/RZ.
        x = rightX; y = rightY;
      }
      String direction = "";
      if (Math.abs(x) > 0.60f || Math.abs(y) > 0.60f) {
        if (Math.abs(x) >= Math.abs(y)) direction = x < 0 ? "left" : "right";
        else direction = y < 0 ? "up" : "down";
      }
      long now = android.os.SystemClock.uptimeMillis();
      if (direction.isEmpty()) {
        lastAnalogDirection = "";
      } else if (!direction.equals(lastAnalogDirection) || now - lastAnalogMoveAt >= 230) {
        lastAnalogDirection = direction;
        lastAnalogMoveAt = now;
        webView.evaluateJavascript(
            "if(window.thorVaultMoveControllerFocus){window.thorVaultMoveControllerFocus(" +
            JSONObject.quote(direction) + ");}", null
        );
        return true;
      } else {
        return true;
      }
    }
    return super.dispatchGenericMotionEvent(event);
  }

  @Override protected void onPause() {
    if (webView != null) {
      webView.evaluateJavascript(
          "if(window.thorVaultAppPaused){window.thorVaultAppPaused();}",
          null
      );
    }
    super.onPause();
  }

  @Override protected void onResume() {
    super.onResume();
    if (webView != null) {
      webView.post(() -> webView.evaluateJavascript(
          "if(window.thorVaultAppResumed){window.thorVaultAppResumed();}",
          null
      ));
    }
  }

  private List<String> getStoredGameTreeUris() {
    LinkedHashSet<String> values = new LinkedHashSet<>();
    String raw = prefs.getString("game_tree_uris", "");
    if (!raw.isEmpty()) {
      try {
        JSONArray array = new JSONArray(raw);
        for (int i = 0; i < array.length(); i++) {
          String value = array.optString(i, "");
          if (!value.isEmpty()) values.add(value);
        }
      } catch (Exception ignored) {
        // Migrate from the legacy single-folder preference below.
      }
    }
    String legacy = prefs.getString("game_tree_uri", "");
    if (!legacy.isEmpty()) values.add(legacy);
    return new ArrayList<>(values);
  }

  private void saveGameTreeUris(List<String> uris) {
    LinkedHashSet<String> unique = new LinkedHashSet<>();
    if (uris != null) {
      for (String uri : uris) if (uri != null && !uri.isEmpty()) unique.add(uri);
    }
    JSONArray json = new JSONArray();
    for (String uri : unique) json.put(uri);
    List<String> stored = new ArrayList<>(unique);
    String primary = stored.isEmpty() ? "" : stored.get(stored.size() - 1);
    prefs.edit().putString("game_tree_uris", json.toString())
        .putString("game_tree_uri", primary).commit();
  }

  private void releaseTreePermission(Uri uri) {
    int flags = 0;
    if (hasPersistedReadPermission(uri)) flags |= Intent.FLAG_GRANT_READ_URI_PERMISSION;
    if (hasPersistedWritePermission(uri)) flags |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    if (flags != 0) {
      try { getContentResolver().releasePersistableUriPermission(uri, flags); }
      catch (SecurityException ignored) { /* Provider may have removed the grant already. */ }
    }
  }

  private void persistSelectedTree(Uri uri) {
    int readFlag = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    int writeFlag = Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    int persistedFlags = 0;
    String permissionMode = "temporary";
    String warning = "";
    try {
      getContentResolver().takePersistableUriPermission(uri, readFlag | writeFlag);
      persistedFlags = readFlag | writeFlag;
      permissionMode = "read-write";
    } catch (SecurityException readWriteError) {
      try {
        getContentResolver().takePersistableUriPermission(uri, readFlag);
        persistedFlags = readFlag;
        permissionMode = "read-only";
        warning = "The provider granted read-only persistent access.";
      } catch (SecurityException readError) {
        warning = "Android did not grant persistent access. The folder may stop working after restart.";
      }
    }
    DocumentFile root = DocumentFile.fromTreeUri(this, uri);
    boolean readable = root != null && root.exists() && root.canRead();
    List<String> uris = getStoredGameTreeUris();
    if (!uris.contains(uri.toString())) uris.add(uri.toString());
    saveGameTreeUris(uris);
    boolean committed = prefs.edit()
        .putString("game_tree_status", readable ? "granted" : "unreadable")
        .putString("game_tree_permission_mode", permissionMode)
        .putInt("game_tree_persisted_flags", persistedFlags)
        .putString("game_tree_error", readable ? warning :
            "The selected folder was returned, but Android reports that it is not readable.")
        .commit();
    if (!committed) {
      prefs.edit().putString("game_tree_status", "storage-error")
          .putString("game_tree_error", "ThorVault could not save the selected folder URI.").apply();
    }
    notifyFolderChanged();
  }

  private void notifyFolderChanged() {
    if (webView == null) return;
    webView.post(() -> webView.evaluateJavascript(
        "if(window.thorVaultNativeFolderChanged){" +
        "window.thorVaultNativeFolderChanged(" +
        JSONObject.quote(folderStatusJson()) +
        ");}",
        null
    ));
  }

  private boolean hasPersistedReadPermission(Uri treeUri) {
    for (UriPermission permission : getContentResolver().getPersistedUriPermissions()) {
      if (treeUri.equals(permission.getUri()) && permission.isReadPermission()) return true;
    }
    return false;
  }

  private boolean hasPersistedWritePermission(Uri treeUri) {
    for (UriPermission permission : getContentResolver().getPersistedUriPermissions()) {
      if (treeUri.equals(permission.getUri()) && permission.isWritePermission()) return true;
    }
    return false;
  }

  private String folderStatusJson() {
    try {
      List<String> uris = getStoredGameTreeUris();
      JSONArray locations = new JSONArray();
      JSONObject primary = null;
      String preferred = prefs.getString("game_tree_uri", "");
      for (String value : uris) {
        Uri uri = Uri.parse(value);
        DocumentFile root = DocumentFile.fromTreeUri(this, uri);
        boolean exists = root != null && root.exists();
        boolean readable = exists && root.canRead();
        boolean writable = exists && root.canWrite();
        boolean persistedRead = hasPersistedReadPermission(uri);
        boolean persistedWrite = hasPersistedWritePermission(uri);
        JSONObject location = new JSONObject()
            .put("uri", value).put("folderUri", value)
            .put("folderName", root == null ? "Unknown folder" : root.getName())
            .put("exists", exists).put("readable", readable).put("writable", writable)
            .put("persistedRead", persistedRead).put("persistedWrite", persistedWrite)
            .put("permissionMode", persistedWrite ? "read-write" : (persistedRead ? "read-only" : "temporary"))
            .put("status", readable ? "available" : "unavailable")
            .put("error", readable ? "" : "Folder is unavailable or its Android permission was revoked.");
        locations.put(location);
        if (primary == null || value.equals(preferred)) primary = location;
      }
      JSONObject result = new JSONObject()
          .put("ok", true).put("stored", !uris.isEmpty()).put("locationCount", uris.size())
          .put("locations", locations).put("status", uris.isEmpty() ? "none" : "stored")
          .put("permissionMode", primary == null ? "none" : primary.optString("permissionMode", "none"))
          .put("error", prefs.getString("game_tree_error", ""));
      if (primary == null) {
        result.put("folderUri", JSONObject.NULL).put("folderName", JSONObject.NULL)
            .put("persistedRead", false).put("persistedWrite", false)
            .put("readable", false).put("writable", false).put("exists", false);
      } else {
        result.put("folderUri", primary.optString("folderUri", ""))
            .put("folderName", primary.optString("folderName", ""))
            .put("persistedRead", primary.optBoolean("persistedRead", false))
            .put("persistedWrite", primary.optBoolean("persistedWrite", false))
            .put("readable", primary.optBoolean("readable", false))
            .put("writable", primary.optBoolean("writable", false))
            .put("exists", primary.optBoolean("exists", false));
      }
      return result.toString();
    } catch (Exception error) { return failure(error); }
  }

  private final class Bridge {
    @JavascriptInterface public boolean showPokemonOnBottomScreen(String json) {
      return updateBottomScreenPokemon(json);
    }

    @JavascriptInterface public void clearPokemonOnBottomScreen() {
      if (prefs != null && prefs.getBoolean(PREF_DUAL_SCREEN_ENABLED, true)) {
        updateBottomScreenPokemon("{}");
      } else {
        closeSecondaryScreens();
      }
    }

    @JavascriptInterface public boolean isAndroidApp() { return true; }

    @JavascriptInterface public void importVaultJsonAsync(String requestId) {
      pendingVaultJsonImportRequestId = requestId == null ? "" : requestId;
      runOnUiThread(() -> {
        try {
          vaultJsonImportPicker.launch(new String[] {"application/json", "text/*", "*/*"});
        } catch (Exception error) {
          String id = pendingVaultJsonImportRequestId;
          pendingVaultJsonImportRequestId = "";
          notifyUpdatePage("window.thorVaultNativeVaultImportResult", id,
              updateResult(false, error.getMessage() == null ? "Could not open Android's file picker." : error.getMessage()));
        }
      });
    }

    @JavascriptInterface public void exportVaultJsonAsync(String requestId, String filename, String json) {
      if (json == null || json.isEmpty()) {
        notifyUpdatePage("window.thorVaultNativeVaultExportResult", requestId,
            updateResult(false, "There is no ThorVault data to export."));
        return;
      }
      if (json.getBytes(StandardCharsets.UTF_8).length > 16L * 1024L * 1024L) {
        notifyUpdatePage("window.thorVaultNativeVaultExportResult", requestId,
            updateResult(false, "The JSON backup is larger than the 16 MB export limit."));
        return;
      }
      pendingVaultJsonExportRequestId = requestId == null ? "" : requestId;
      pendingVaultJsonExportContent = json;
      String safeName = filename == null || filename.trim().isEmpty() ? "thorvault-backup.json" : filename;
      if (!safeName.toLowerCase(Locale.ROOT).endsWith(".json")) safeName += ".json";
      final String outputName = safeName;
      runOnUiThread(() -> {
        try {
          vaultJsonExportPicker.launch(outputName);
        } catch (Exception error) {
          String id = pendingVaultJsonExportRequestId;
          pendingVaultJsonExportRequestId = "";
          pendingVaultJsonExportContent = "";
          notifyUpdatePage("window.thorVaultNativeVaultExportResult", id,
              updateResult(false, error.getMessage() == null ? "Could not open Android's save picker." : error.getMessage()));
        }
      });
    }

    @JavascriptInterface public String getInstalledAppInfo() {
      try {
        PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
        return new JSONObject().put("ok", true)
            .put("versionName", info.versionName == null ? APP_VERSION_NAME : info.versionName)
            .put("versionCode", currentVersionCode())
            .put("developmentBuild", getPackageName().endsWith(".debug"))
            .put("webAssetVersion", prefs.getString("web_asset_version", "bundled-" + APP_VERSION_NAME))
            .toString();
      } catch (Exception error) { return failure(error); }
    }

    @JavascriptInterface public void checkForAppUpdateAsync(String requestId) {
      new Thread(() -> {
        JSONObject result;
        try { result = fetchLatestAppUpdate(); }
        catch (Exception error) { result = updateResult(false, error.getMessage()); }
        notifyUpdatePage("window.thorVaultNativeAppUpdateResult", requestId, result);
      }, "ThorVault-AppUpdateCheck").start();
    }

    @JavascriptInterface public void installLatestAppUpdateAsync(String requestId) {
      new Thread(() -> {
        try {
          JSONObject update = fetchLatestAppUpdate();
          if (!update.optBoolean("updateAvailable", false)) {
            notifyUpdatePage("window.thorVaultNativeAppUpdateResult", requestId,
                update.put("operation", "install").put("message", "ThorVault is already up to date."));
            return;
          }
          String url = update.getString("apkUrl");
          String expectedSha = update.getString("sha256");
          File apk = downloadVerifiedUpdate(url, expectedSha, "ThorVault-update.apk", MAX_UPDATE_APK_BYTES);
          if (!apkMatchesInstalledSignature(apk)) {
            throw new IllegalStateException("This APK is signed with ThorVault's permanent release key, but the installed app uses a different signing key. This is the one-time migration from the old GitHub debug build. Export your Vault from Backup → JSON backup, uninstall the old app once, then install ThorVault.apk from the GitHub Release page. Future signed updates can install over the app.");
          }
          runOnUiThread(() -> prepareApkInstallation(apk, requestId));
        } catch (Exception error) {
          notifyUpdatePage("window.thorVaultNativeAppUpdateResult", requestId,
              putUpdateField(updateResult(false, error.getMessage()), "operation", "install"));
        }
      }, "ThorVault-AppUpdateInstall").start();
    }

    @JavascriptInterface public void checkForWebUpdateAsync(String requestId) {
      new Thread(() -> {
        JSONObject result;
        try { result = fetchLatestWebUpdate(); }
        catch (Exception error) { result = updateResult(false, error.getMessage()); }
        notifyUpdatePage("window.thorVaultNativeWebUpdateResult", requestId, result);
      }, "ThorVault-WebUpdateCheck").start();
    }

    @JavascriptInterface public void installLatestWebUpdateAsync(String requestId) {
      new Thread(() -> {
        try {
          JSONObject update = fetchLatestWebUpdate();
          if (!update.optBoolean("updateAvailable", false)) {
            notifyUpdatePage("window.thorVaultNativeWebUpdateResult", requestId,
                update.put("message", "The interface is already up to date."));
            return;
          }
          File zip = downloadVerifiedUpdate(update.getString("zipUrl"), update.getString("sha256"),
              "ThorVault-web-update.zip", MAX_WEB_UPDATE_BYTES);
          File installed = installWebUpdateBundle(zip);
          prefs.edit().putString("web_asset_version", update.getString("webVersion"))
              .putInt("web_asset_app_version_code", currentVersionCode()).commit();
          JSONObject done = updateResult(true, "Interface update installed. ThorVault is reloading the updated interface.");
          done.put("operation", "install").put("installedWebVersion", update.getString("webVersion"));
          notifyUpdatePage("window.thorVaultNativeWebUpdateResult", requestId, done);
          runOnUiThread(() -> webView.postDelayed(() -> clearWebCachesAndReload(), 900));
        } catch (Exception error) {
          notifyUpdatePage("window.thorVaultNativeWebUpdateResult", requestId,
              putUpdateField(updateResult(false, error.getMessage()), "operation", "install"));
        }
      }, "ThorVault-WebUpdateInstall").start();
    }

    @JavascriptInterface public String getDualScreenStatus() {
      return dualScreenStatusJson("");
    }

    @JavascriptInterface public String setDualScreenEnabled(boolean enabled) {
      if (prefs != null) prefs.edit().putBoolean(PREF_DUAL_SCREEN_ENABLED, enabled).apply();
      if (!enabled) {
        closeSecondaryScreens();
        saveDisplayStatus("Single-screen mode enabled. The secondary panel has been closed.");
        return dualScreenStatusJson("");
      }
      boolean shown = updateBottomScreenPokemon(prefs.getString(PREF_LAST_SECONDARY_JSON, "{}"));
      if (!shown) {
        Display other = findOtherDisplay();
        if (other == null) saveDisplayStatus("Dual-screen mode is enabled, but Android exposes only one display to ThorVault.");
        else saveDisplayStatus("Dual-screen mode is enabled, but Android could not open display " + other.getDisplayId() + ". Check the status below for detected displays and launch errors.");
      }
      return dualScreenStatusJson("");
    }

    @JavascriptInterface public String swapDisplayRoles() {
      if (prefs != null) prefs.edit().putBoolean(PREF_DUAL_SCREEN_ENABLED, true).apply();
      Display other = findOtherDisplay();
      if (other == null) {
        saveDisplayStatus("Cannot swap screen roles because Android exposes only one display to ThorVault.");
        return dualScreenStatusJson("");
      }
      final int currentId = currentDisplayId();
      final int targetId = other.getDisplayId();
      runOnUiThread(() -> {
        try {
          preserveSecondaryScreensForRoleSwap = true;
          Intent intent = new Intent(MainActivity.this, MainActivity.class);
          intent.putExtra(EXTRA_ROLE_SWAP_LAUNCH, true);
          intent.putExtra(EXTRA_EXPECTED_DISPLAY_ID, targetId);
          intent.putExtra(EXTRA_PREVIOUS_DISPLAY_ID, currentId);
          intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
          ActivityOptions options = ActivityOptions.makeBasic();
          options.setLaunchDisplayId(targetId);
          startActivity(intent, options.toBundle());
          saveDisplayStatus("Requesting screen-role swap to display " + targetId + "…");
        } catch (Exception error) {
          preserveSecondaryScreensForRoleSwap = false;
          saveDisplayStatus("Could not swap screen roles: " + error.getClass().getSimpleName() +
              (error.getMessage() == null ? "" : " — " + error.getMessage()));
        }
      });
      try {
        JSONObject result = new JSONObject(dualScreenStatusJson(""));
        result.put("ok", true).put("message", "Requesting screen-role swap to display " + targetId + "…");
        return result.toString();
      } catch (Exception ignored) { return dualScreenStatusJson("Requesting screen-role swap…"); }
    }

    @JavascriptInterface public void chooseGameFolder() {
      runOnUiThread(() -> {
        String current = prefs.getString("game_tree_uri", "");
        folderPicker.launch(current.isEmpty() ? null : Uri.parse(current));
      });
    }

    @JavascriptInterface public String getFolderStatus() { return folderStatusJson(); }

    @JavascriptInterface public String forgetGameLocation(String uriText) {
      try {
        if (uriText == null || uriText.isEmpty()) throw new IllegalArgumentException("Select a scan location to remove.");
        List<String> uris = getStoredGameTreeUris();
        if (!uris.remove(uriText)) return new JSONObject().put("ok", true).put("removed", false).toString();
        releaseTreePermission(Uri.parse(uriText));
        saveGameTreeUris(uris);
        prefs.edit().putString("game_tree_status", uris.isEmpty() ? "none" : "stored")
            .putString("game_tree_error", "").apply();
        notifyFolderChanged();
        return new JSONObject().put("ok", true).put("removed", true).toString();
      } catch (Exception error) { return failure(error); }
    }

    @JavascriptInterface public String forgetAllGameFolders() {
      try {
        List<String> uris = getStoredGameTreeUris();
        for (String value : uris) releaseTreePermission(Uri.parse(value));
        saveGameTreeUris(new ArrayList<String>());
        prefs.edit().putString("game_tree_status", "none").putString("game_tree_error", "")
            .putString("game_tree_permission_mode", "none").putInt("game_tree_persisted_flags", 0).commit();
        notifyFolderChanged();
        return new JSONObject().put("ok", true).toString();
      } catch (Exception error) { return failure(error); }
    }

    @JavascriptInterface public String forgetGameFolder() { return forgetAllGameFolders(); }

    @JavascriptInterface public String scanGames() {
      return MainActivity.this.scanGamesJson(null, null);
    }

    @JavascriptInterface public void scanGamesAsync(String requestId, String selectedUrisJson) {
      AtomicBoolean cancelled = new AtomicBoolean(false);
      activeScans.put(requestId, cancelled);
      new Thread(() -> {
        String result;
        try {
          result = MainActivity.this.scanGamesJson(selectedUrisJson, new ScanRun(requestId, cancelled));
        } catch (Exception error) { result = failure(error); }
        finally { activeScans.remove(requestId); }
        final String completedResult = result;
        webView.post(() -> webView.evaluateJavascript(
            "if(window.thorVaultNativeScanResult){window.thorVaultNativeScanResult(" +
            JSONObject.quote(requestId) + "," + JSONObject.quote(completedResult) + ");}", null
        ));
      }, "ThorVault-Scan-" + requestId).start();
    }

    @JavascriptInterface public void cancelGamesScan(String requestId) {
      AtomicBoolean cancelled = activeScans.get(requestId);
      if (cancelled != null) cancelled.set(true);
    }

    @JavascriptInterface public String readSave(String uriText) {
      try {
        Uri uri = Uri.parse(uriText);
        byte[] data = read(uri);
        return new JSONObject().put("ok", true).put("name", name(uri))
            .put("size", data.length).put("sha256", sha(data))
            .put("base64", Base64.encodeToString(data, Base64.NO_WRAP)).toString();
      } catch (Exception error) { return failure(error); }
    }

    private String inspectSaveFileJson(String uriText) {
      try {
        Uri uri = Uri.parse(uriText);
        byte[] data = read(uri);
        DocumentFile file = DocumentFile.fromSingleUri(MainActivity.this, uri);
        return new JSONObject()
            .put("ok", true)
            .put("uri", uriText)
            .put("name", name(uri))
            .put("size", data.length)
            .put("sha256", sha(data))
            .put("lastModified", file == null ? 0 : file.lastModified())
            .toString();
      } catch (Exception error) {
        return failure(error);
      }
    }

    @JavascriptInterface public String inspectSaveFile(String uriText) {
      return inspectSaveFileJson(uriText);
    }

    @JavascriptInterface public void inspectSaveFileAsync(String requestId, String uriText) {
      new Thread(() -> {
        String result = inspectSaveFileJson(uriText);
        webView.post(() -> webView.evaluateJavascript(
            "if(window.thorVaultNativeSaveFingerprintResult){" +
            "window.thorVaultNativeSaveFingerprintResult(" +
            JSONObject.quote(requestId) + "," +
            JSONObject.quote(result) +
            ");}",
            null
        ));
      }, "ThorVault-SaveFingerprint").start();
    }

    @JavascriptInterface public String applySave(String uriText, String base64) {
      try {
        Uri target = Uri.parse(uriText);
        byte[] original = read(target);
        byte[] replacement = Base64.decode(base64, Base64.DEFAULT);

        if (replacement.length == 0)
          throw new IllegalStateException("Generated save is empty.");

        String originalSha = sha(original);
        String expectedSha = sha(replacement);
        if (originalSha.equals(expectedSha))
          throw new IllegalStateException(
              "The generated save is identical to the current device save. Nothing was written."
          );

        Uri treeUri = findTreeForDocument(target);
        if (treeUri == null)
          throw new IllegalStateException("The active save is not inside a remembered scan location. Add its parent folder again before applying.");
        DocumentFile root = DocumentFile.fromTreeUri(MainActivity.this, treeUri);
        if (root == null || !root.canWrite())
          throw new IllegalStateException("Granted folder is not writable.");

        DocumentFile backups = root.findFile("ThorVault Backups");
        if (backups == null)
          backups = root.createDirectory("ThorVault Backups");
        if (backups == null)
          throw new IllegalStateException("Could not create backup folder.");

        BackupRecord backupRecord = createVerifiedBackup(backups, target, original, "pre-apply-original");
        String backupName = backupRecord.name;
        String backupSha = backupRecord.sha256;
        boolean backupRecordSaved = prefs.edit()
            .putString("last_apply_target_uri", uriText)
            .putString("last_apply_target_name", name(target))
            .putString("last_apply_backup_uri", backupRecord.uri)
            .putString("last_apply_backup_name", backupName)
            .putString("last_apply_original_sha256", originalSha)
            .putString("last_apply_written_sha256", "")
            .putLong("last_apply_byte_length", original.length)
            .putLong("last_apply_timestamp", 0L)
            .commit();
        if (!backupRecordSaved)
          throw new IllegalStateException("The verified backup was created, but ThorVault could not save its recovery record. No save changes were applied. Backup: " + backupName);

        String actualSha;
        try {
          write(target, replacement);
          byte[] written = read(target);
          actualSha = sha(written);
          if (!expectedSha.equals(actualSha) || written.length != replacement.length)
            throw new IllegalStateException("The written save did not match the requested bytes.");
        } catch (Exception writeError) {
          try {
            write(target, original);
            byte[] rollback = read(target);
            if (rollback.length != original.length || !originalSha.equals(sha(rollback)))
              throw new IllegalStateException("The restored bytes did not match the original save.");
          } catch (Exception rollbackError) {
            throw new IllegalStateException(
                "Apply failed and automatic rollback could not be verified. Keep the verified backup: " + backupName,
                rollbackError
            );
          }
          throw new IllegalStateException(
              "Apply failed; the original save was restored and verified. Backup: " + backupName,
              writeError
          );
        }

        long appliedAt = System.currentTimeMillis();
        prefs.edit()
            .putString("last_apply_target_uri", uriText)
            .putString("last_apply_target_name", name(target))
            .putString("last_apply_backup_uri", backupRecord.uri)
            .putString("last_apply_backup_name", backupName)
            .putString("last_apply_original_sha256", originalSha)
            .putString("last_apply_written_sha256", actualSha)
            .putLong("last_apply_byte_length", replacement.length)
            .putLong("last_apply_timestamp", appliedAt)
            .commit();

        return new JSONObject()
            .put("ok", true)
            .put("targetName", name(target))
            .put("backupName", backupName)
            .put("backupUri", backupRecord.uri)
            .put("originalSha256", originalSha)
            .put("backupSha256", backupSha)
            .put("writtenSha256", actualSha)
            .put("byteLength", replacement.length)
            .put("appliedAt", appliedAt)
            .put("verified", true)
            .toString();
      } catch (Exception error) {
        return failure(error);
      }
    }

    @JavascriptInterface public String getLastApplyInfo() {
      try {
        String targetUri = prefs.getString("last_apply_target_uri", "");
        String backupUri = prefs.getString("last_apply_backup_uri", "");
        if (targetUri.isEmpty() || backupUri.isEmpty())
          return new JSONObject()
              .put("ok", true)
              .put("present", false)
              .toString();

        boolean backupReadable = false;
        try {
          backupReadable = read(Uri.parse(backupUri)).length > 0;
        } catch (Exception ignored) {}

        return new JSONObject()
            .put("ok", true)
            .put("present", true)
            .put("targetUri", targetUri)
            .put("targetName", prefs.getString("last_apply_target_name", ""))
            .put("backupUri", backupUri)
            .put("backupName", prefs.getString("last_apply_backup_name", ""))
            .put("originalSha256",
                prefs.getString("last_apply_original_sha256", ""))
            .put("writtenSha256",
                prefs.getString("last_apply_written_sha256", ""))
            .put("byteLength",
                prefs.getLong("last_apply_byte_length", 0))
            .put("appliedAt",
                prefs.getLong("last_apply_timestamp", 0))
            .put("backupReadable", backupReadable)
            .toString();
      } catch (Exception error) {
        return failure(error);
      }
    }

    @JavascriptInterface public String restoreLastAppliedBackup() {
      try {
        String targetText = prefs.getString("last_apply_target_uri", "");
        String backupText = prefs.getString("last_apply_backup_uri", "");
        String backupName = prefs.getString("last_apply_backup_name", "");
        String expectedOriginalSha =
            prefs.getString("last_apply_original_sha256", "");

        if (targetText.isEmpty() || backupText.isEmpty())
          throw new IllegalStateException("No applied-save backup is recorded.");

        Uri target = Uri.parse(targetText);
        Uri backupUri = Uri.parse(backupText);
        byte[] backupData = read(backupUri);
        String backupSha = sha(backupData);

        if (backupData.length == 0)
          throw new IllegalStateException("The recorded backup is empty.");
        if (!expectedOriginalSha.isEmpty() &&
            !expectedOriginalSha.equals(backupSha))
          throw new IllegalStateException(
              "The recorded backup failed SHA-256 verification. Restore was cancelled."
          );

        // Preserve the current save before restoration, so Restore itself
        // never destroys the state being replaced.
        byte[] current = read(target);
        String currentSha = sha(current);

        Uri treeUri = findTreeForDocument(target);
        if (treeUri == null)
          throw new IllegalStateException("The target save's parent folder permission is no longer available. Re-add that scan location before restoring.");
        DocumentFile root = DocumentFile.fromTreeUri(MainActivity.this, treeUri);
        if (root == null || !root.canWrite())
          throw new IllegalStateException("The active save's scan location is not writable.");
        DocumentFile backups = root.findFile("ThorVault Backups");
        if (backups == null) backups = root.createDirectory("ThorVault Backups");
        if (backups == null) throw new IllegalStateException("Could not access backup folder.");

        BackupRecord beforeRestore = createVerifiedBackup(backups, target, current, "pre-restore-current");
        String beforeRestoreName = beforeRestore.name;
        String preRestoreSha = beforeRestore.sha256;

        byte[] restored;
        String restoredSha;
        try {
          write(target, backupData);
          restored = read(target);
          restoredSha = sha(restored);
          if (!backupSha.equals(restoredSha) || restored.length != backupData.length)
            throw new IllegalStateException("The restored bytes did not match the selected backup.");
        } catch (Exception restoreError) {
          try {
            write(target, current);
            byte[] rollback = read(target);
            if (rollback.length != current.length || !currentSha.equals(sha(rollback)))
              throw new IllegalStateException("The pre-restore bytes did not match the save that was present before restore.");
          } catch (Exception rollbackError) {
            throw new IllegalStateException(
                "Restore failed and automatic rollback could not be verified. Keep the pre-restore safety backup: " + beforeRestoreName,
                rollbackError
            );
          }
          throw new IllegalStateException(
              "Restore failed; the save that was present before restore was restored and verified. Safety backup: " + beforeRestoreName,
              restoreError
          );
        }

        long restoredAt = System.currentTimeMillis();
        prefs.edit()
            .putLong("last_restore_timestamp", restoredAt)
            .putString("last_restore_sha256", restoredSha)
            .putString("last_restore_safety_backup_name", beforeRestoreName)
            .remove("last_apply_target_uri").remove("last_apply_target_name")
            .remove("last_apply_backup_uri").remove("last_apply_backup_name")
            .remove("last_apply_original_sha256").remove("last_apply_written_sha256")
            .remove("last_apply_byte_length").remove("last_apply_timestamp")
            .commit();

        return new JSONObject()
            .put("ok", true)
            .put("targetName", name(target))
            .put("restoredBackupName", backupName)
            .put("restoredSha256", restoredSha)
            .put("preRestoreBackupName", beforeRestoreName)
            .put("preRestoreSha256", preRestoreSha)
            .put("byteLength", restored.length)
            .put("restoredAt", restoredAt)
            .put("verified", true)
            .toString();
      } catch (Exception error) {
        return failure(error);
      }
    }

    private String performHttpRequest(
        String method,
        String urlText,
        String headersJson,
        String bodyBase64,
        int timeoutMs
    ) {
      HttpURLConnection connection = null;
      try {
        URL url = new URL(urlText);
        String protocol = url.getProtocol();
        if (!"http".equalsIgnoreCase(protocol) &&
            !"https".equalsIgnoreCase(protocol))
          throw new IllegalArgumentException(
              "Only HTTP(S) server URLs are supported."
          );

        connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod(
            method == null ? "GET" : method.toUpperCase(Locale.ROOT)
        );
        int timeout = Math.max(
            1500,
            Math.min(timeoutMs <= 0 ? 60000 : timeoutMs, 120000)
        );
        connection.setConnectTimeout(timeout);
        connection.setReadTimeout(timeout);
        connection.setUseCaches(false);
        connection.setInstanceFollowRedirects(true);

        JSONObject headers = new JSONObject(
            headersJson == null || headersJson.isEmpty() ? "{}" : headersJson
        );
        Iterator<String> keys = headers.keys();
        while (keys.hasNext()) {
          String key = keys.next();
          connection.setRequestProperty(key, headers.optString(key, ""));
        }
        connection.setRequestProperty(
            "X-ThorVault-Client-Version", APP_VERSION_NAME
        );
        connection.setRequestProperty("X-ThorVault-Api-Version", "1");
        connection.setRequestProperty(
            "X-ThorVault-Device-Id",
            prefs.getString("device_id", "")
        );
        connection.setRequestProperty(
            "X-ThorVault-Device-Name",
            prefs.getString("device_name", "AYN Thor")
        );
        connection.setRequestProperty("X-ThorVault-Platform", "android");

        byte[] requestBody = bodyBase64 == null || bodyBase64.isEmpty()
            ? new byte[0]
            : Base64.decode(bodyBase64, Base64.DEFAULT);
        if (requestBody.length > 0) {
          connection.setDoOutput(true);
          connection.setFixedLengthStreamingMode(requestBody.length);
          try (OutputStream output = connection.getOutputStream()) {
            output.write(requestBody);
            output.flush();
          }
        }

        int status = connection.getResponseCode();
        InputStream stream = status >= 400
            ? connection.getErrorStream()
            : connection.getInputStream();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (stream != null) {
          try (InputStream input = stream) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) >= 0) {
              if (output.size() + count > 50 * 1024 * 1024)
                throw new IllegalStateException(
                    "Server response exceeds the 50 MB limit."
                );
              output.write(buffer, 0, count);
            }
          }
        }

        JSONObject responseHeaders = new JSONObject();
        for (Map.Entry<String, List<String>> entry :
            connection.getHeaderFields().entrySet()) {
          if (entry.getKey() == null ||
              entry.getValue() == null ||
              entry.getValue().isEmpty()) continue;
          responseHeaders.put(entry.getKey(), entry.getValue().get(0));
        }

        return new JSONObject()
            .put("ok", true)
            .put("status", status)
            .put("url", urlText)
            .put("headers", responseHeaders)
            .put(
                "bodyBase64",
                Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
            )
            .toString();
      } catch (Exception error) {
        return failure(error);
      } finally {
        if (connection != null) connection.disconnect();
      }
    }

    @JavascriptInterface public String httpRequest(
        String method,
        String urlText,
        String headersJson,
        String bodyBase64,
        int timeoutMs
    ) {
      return performHttpRequest(
          method, urlText, headersJson, bodyBase64, timeoutMs
      );
    }

    @JavascriptInterface public void httpRequestAsync(
        String requestId,
        String method,
        String urlText,
        String headersJson,
        String bodyBase64,
        int timeoutMs
    ) {
      new Thread(() -> {
        String result = performHttpRequest(
            method, urlText, headersJson, bodyBase64, timeoutMs
        );
        webView.post(() -> webView.evaluateJavascript(
            "if(window.thorVaultNativeHttpResult){" +
            "window.thorVaultNativeHttpResult(" +
            JSONObject.quote(requestId) + "," +
            JSONObject.quote(result) +
            ");}",
            null
        ));
      }, "ThorVault-HTTP").start();
    }

    @JavascriptInterface public void storeVault(String json, boolean dirty) {
      prefs.edit()
          .putString("vault_json", json == null ? "" : json)
          .putBoolean("vault_dirty", dirty)
          .apply();
    }
    @JavascriptInterface public String getStoredVault() { return prefs.getString("vault_json", ""); }

    @JavascriptInterface public void storeRecoveryVault(String json, String reason) {
      prefs.edit()
          .putString("recovery_vault_json", json == null ? "" : json)
          .putString("recovery_vault_reason", reason == null ? "" : reason)
          .putLong("recovery_vault_timestamp", System.currentTimeMillis())
          .commit();
    }

    @JavascriptInterface public String getRecoveryVaultInfo() {
      try {
        String json = prefs.getString("recovery_vault_json", "");
        JSONObject result = new JSONObject()
            .put("ok", true)
            .put("present", !json.isEmpty())
            .put("reason", prefs.getString("recovery_vault_reason", ""))
            .put("timestamp", prefs.getLong("recovery_vault_timestamp", 0));
        if (!json.isEmpty()) {
          JSONObject vault = new JSONObject(json);
          JSONArray entries = vault.optJSONArray("entries");
          result.put("entries", entries == null ? 0 : entries.length());
        }
        return result.toString();
      } catch (Exception error) {
        return failure(error);
      }
    }

    @JavascriptInterface public void setLastServerSha256(String sha256, String serverId) {
      prefs.edit()
          .putString("last_server_sha256", sha256 == null ? "" : sha256)
          .putString("last_server_id", serverId == null ? "" : serverId)
          .apply();
    }
    @JavascriptInterface public void scheduleSync() { SyncScheduler.enqueueNow(MainActivity.this); }
    @JavascriptInterface public void saveServerConfig(String url, String token, String name) {
      prefs.edit().putString("server_url", url).putString("server_token", token)
          .putString("device_name", name).apply();
      SyncScheduler.enqueueNow(MainActivity.this);
    }
    @JavascriptInterface public String getServerConfig() {
      try {
        return new JSONObject().put("serverUrl", prefs.getString("server_url", ""))
            .put("token", prefs.getString("server_token", ""))
            .put("deviceName", prefs.getString("device_name", "AYN Thor")).toString();
      } catch (Exception error) { return "{}"; }
    }
  }

  private String buildAppAssetUrl() {
    String webVersion = prefs == null ? "bundled-" + APP_VERSION_NAME : prefs.getString("web_asset_version", "bundled-" + APP_VERSION_NAME);
    return "https://appassets.androidplatform.net/assets/www/index.html?v=" + currentVersionCode() + "&web=" + Uri.encode(webVersion);
  }

  private WebResourceResponse serveWebUpdateAsset(String requestPath) {
    try {
      if (requestPath == null || requestPath.contains("..") || requestPath.startsWith("/")) return null;
      File root = new File(new File(getFilesDir(), "web-updates"), "current").getCanonicalFile();
      File target = new File(root, requestPath).getCanonicalFile();
      if (!target.getPath().startsWith(root.getPath() + File.separator) || !target.isFile()) return null;
      String extension = "";
      int dot = target.getName().lastIndexOf('.');
      if (dot >= 0) extension = target.getName().substring(dot + 1).toLowerCase(Locale.US);
      String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
      if ("wasm".equals(extension)) mime = "application/wasm";
      if (mime == null) mime = "application/octet-stream";
      return new WebResourceResponse(mime, null, new FileInputStream(target));
    } catch (Exception ignored) { return null; }
  }

  private int currentVersionCode() {
    try {
      PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
      if (Build.VERSION.SDK_INT >= 28) return (int) info.getLongVersionCode();
      return info.versionCode;
    } catch (Exception ignored) { return 1231; }
  }

  private byte[] readLimited(InputStream input, long maximumBytes) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    byte[] buffer = new byte[8192];
    long total = 0;
    int count;
    while ((count = input.read(buffer)) != -1) {
      total += count;
      if (total > maximumBytes) throw new IOException("The JSON backup is larger than the 16 MB import limit.");
      output.write(buffer, 0, count);
    }
    return output.toByteArray();
  }

  private JSONObject updateResult(boolean ok, String message) {
    try { return new JSONObject().put("ok", ok).put(ok ? "message" : "error", message == null ? "Update operation failed." : message); }
    catch (Exception ignored) { return new JSONObject(); }
  }

  // JSONObject.put() declares JSONException on Android. Keep optional update-result
  // metadata best-effort so callbacks and error paths do not need to throw it.
  private JSONObject putUpdateField(JSONObject result, String key, Object value) {
    try { result.put(key, value); } catch (Exception ignored) {}
    return result;
  }

  private void notifyUpdatePage(String callbackName, String requestId, JSONObject result) {
    try { result.put("requestId", requestId == null ? "" : requestId); } catch (Exception ignored) {}
    String raw = result.toString();
    runOnUiThread(() -> {
      if (webView == null) return;
      String callback = callbackName.startsWith("window.") ? callbackName : "window." + callbackName;
      webView.evaluateJavascript("if(" + callback + "){" + callback + "(" +
          JSONObject.quote(requestId == null ? "" : requestId) + "," + JSONObject.quote(raw) + ");}", null);
    });
  }

  private JSONObject githubGetJson(String urlText, int maxBytes) throws Exception {
    byte[] bytes = readHttpsUrl(urlText, maxBytes, true);
    return new JSONObject(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
  }

  private byte[] readHttpsUrl(String urlText, int maxBytes, boolean githubApi) throws Exception {
    URL url = new URL(urlText);
    if (!"https".equalsIgnoreCase(url.getProtocol())) throw new IllegalArgumentException("Update downloads must use HTTPS.");
    HttpURLConnection connection = null;
    try {
      connection = (HttpURLConnection) url.openConnection();
      connection.setInstanceFollowRedirects(true);
      connection.setConnectTimeout(20000);
      connection.setReadTimeout(45000);
      connection.setRequestProperty("User-Agent", "ThorVaultAndroid/" + APP_VERSION_NAME);
      connection.setRequestProperty("Accept", githubApi ? "application/vnd.github+json" : "application/octet-stream");
      int status = connection.getResponseCode();
      if (status < 200 || status >= 300) throw new IllegalStateException("GitHub update server returned HTTP " + status + ".");
      String finalHost = connection.getURL().getHost().toLowerCase(Locale.US);
      if (!(finalHost.equals("api.github.com") || finalHost.equals("github.com") ||
          finalHost.endsWith(".githubusercontent.com") || finalHost.endsWith(".github.com"))) {
        throw new IllegalStateException("GitHub redirected the update download to an unexpected host.");
      }
      try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
        byte[] buffer = new byte[16384]; int count;
        while ((count = input.read(buffer)) >= 0) {
          if (output.size() + count > maxBytes) throw new IllegalStateException("Update download exceeded the size limit.");
          output.write(buffer, 0, count);
        }
        return output.toByteArray();
      }
    } finally { if (connection != null) connection.disconnect(); }
  }

  private JSONObject findReleaseAsset(JSONObject release, String assetName) throws Exception {
    JSONArray assets = release.optJSONArray("assets");
    if (assets == null) return null;
    for (int i = 0; i < assets.length(); i++) {
      JSONObject asset = assets.optJSONObject(i);
      if (asset != null && assetName.equals(asset.optString("name"))) return asset;
    }
    return null;
  }

  private JSONObject readAssetManifest(JSONObject asset) throws Exception {
    if (asset == null) throw new IllegalStateException("The release is missing its update manifest.");
    String url = asset.optString("browser_download_url", "");
    if (!url.startsWith("https://github.com/sacha-dulieu/thorVault/releases/download/"))
      throw new IllegalStateException("The update manifest URL is not a ThorVault GitHub release asset.");
    return new JSONObject(new String(readHttpsUrl(url, 1024 * 1024, false), java.nio.charset.StandardCharsets.UTF_8));
  }

  private JSONObject fetchLatestAppUpdate() throws Exception {
    int installedCode = currentVersionCode();
    PackageInfo packageInfo = getPackageManager().getPackageInfo(getPackageName(), 0);
    String installedName = packageInfo.versionName == null ? APP_VERSION_NAME : packageInfo.versionName;
    JSONArray releases = new JSONArray(new String(readHttpsUrl(APP_UPDATE_API, 8 * 1024 * 1024, true), java.nio.charset.StandardCharsets.UTF_8));
    JSONObject chosen = null; JSONObject chosenRelease = null;
    int chosenCode = -1;
    for (int i = 0; i < releases.length(); i++) {
      JSONObject release = releases.optJSONObject(i);
      if (release == null || "web-latest".equals(release.optString("tag_name"))) continue;
      JSONObject manifestAsset = findReleaseAsset(release, "thorvault-update.json");
      if (manifestAsset == null) continue;
      JSONObject manifest = readAssetManifest(manifestAsset);
      int code = manifest.optInt("versionCode", -1);
      if (code > chosenCode) { chosenCode = code; chosen = manifest; chosenRelease = release; }
      // GitHub returns releases newest-first. The first app release carrying our
      // manifest is the current published candidate; do not issue one request per old release.
      if (chosen != null) break;
    }
    JSONObject result = updateResult(true, "App release check completed.");
    result.put("installedVersionName", installedName).put("installedVersionCode", installedCode);
    if (chosen == null) {
      result.put("updateAvailable", false).put("hasRelease", false).put("latestVersionName", "No signed release published yet.");
      return result;
    }
    String apkAssetName = chosen.optString("apkAsset", "ThorVault.apk");
    JSONObject apkAsset = findReleaseAsset(chosenRelease, apkAssetName);
    if (apkAsset == null) throw new IllegalStateException("The latest app release manifest points to a missing APK asset.");
    String apkUrl = apkAsset.optString("browser_download_url", "");
    if (!apkUrl.startsWith("https://github.com/sacha-dulieu/thorVault/releases/download/"))
      throw new IllegalStateException("APK download URL is not a ThorVault GitHub release asset.");
    int remoteCode = chosen.optInt("versionCode", -1);
    result.put("hasRelease", true)
        .put("latestVersionName", chosen.optString("versionName", chosenRelease.optString("tag_name")))
        .put("latestVersionCode", remoteCode)
        .put("updateAvailable", remoteCode > installedCode)
        .put("apkUrl", apkUrl)
        .put("sha256", chosen.optString("sha256", ""))
        .put("releaseNotes", chosenRelease.optString("body", ""));
    if (chosen.optString("sha256", "").length() != 64) throw new IllegalStateException("Release manifest has no valid SHA-256 checksum.");
    return result;
  }

  private JSONObject fetchLatestWebUpdate() throws Exception {
    JSONObject release = githubGetJson(WEB_UPDATE_RELEASE_API, 2 * 1024 * 1024);
    JSONObject manifest = readAssetManifest(findReleaseAsset(release, "thorvault-web-update.json"));
    int targetAppCode = manifest.optInt("appVersionCode", -1);
    if (targetAppCode != currentVersionCode()) {
      throw new IllegalStateException("The published interface bundle targets app version code " + targetAppCode + ", but this device runs " + currentVersionCode() + ". Install the matching APK release first.");
    }
    String zipAssetName = manifest.optString("zipAsset", "thorvault-web-update.zip");
    JSONObject zipAsset = findReleaseAsset(release, zipAssetName);
    if (zipAsset == null) throw new IllegalStateException("Web update release is missing its ZIP bundle.");
    String zipUrl = zipAsset.optString("browser_download_url", "");
    if (!zipUrl.startsWith("https://github.com/sacha-dulieu/thorVault/releases/download/"))
      throw new IllegalStateException("Web update URL is not a ThorVault GitHub release asset.");
    String remoteVersion = manifest.optString("webVersion", "");
    String localVersion = prefs.getString("web_asset_version", "bundled-" + APP_VERSION_NAME);
    JSONObject result = updateResult(true, "Interface update check completed.");
    result.put("installedWebVersion", localVersion).put("webVersion", remoteVersion)
        .put("zipUrl", zipUrl).put("sha256", manifest.optString("sha256", ""))
        .put("updateAvailable", !remoteVersion.isEmpty() && !remoteVersion.equals(localVersion));
    if (manifest.optString("sha256", "").length() != 64) throw new IllegalStateException("Web update manifest has no valid SHA-256 checksum.");
    return result;
  }

  private File downloadVerifiedUpdate(String url, String expectedSha, String filename, long maxBytes) throws Exception {
    File directory = new File(getCacheDir(), "updates");
    if (!directory.exists() && !directory.mkdirs()) throw new IllegalStateException("Could not create the update download folder.");
    File destination = new File(directory, filename);
    if (destination.isFile() && expectedSha.equalsIgnoreCase(shaFile(destination))) return destination;
    if (!url.startsWith("https://github.com/sacha-dulieu/thorVault/releases/download/"))
      throw new IllegalArgumentException("Update file is not hosted in the ThorVault GitHub Releases area.");
    byte[] bytes = readHttpsUrl(url, (int)Math.min(maxBytes, Integer.MAX_VALUE), false);
    String actual = sha(bytes);
    if (!actual.equalsIgnoreCase(expectedSha)) throw new IllegalStateException("Downloaded update failed SHA-256 verification. Nothing was installed.");
    File temporary = new File(directory, filename + ".tmp");
    try (FileOutputStream output = new FileOutputStream(temporary)) { output.write(bytes); output.getFD().sync(); }
    if (destination.exists() && !destination.delete()) throw new IllegalStateException("Could not replace the previous cached update file.");
    if (!temporary.renameTo(destination)) throw new IllegalStateException("Could not finalize the verified update download.");
    return destination;
  }

  private String shaFile(File file) throws Exception {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    try (InputStream input = new FileInputStream(file)) {
      byte[] buffer = new byte[16384]; int count;
      while ((count = input.read(buffer)) >= 0) digest.update(buffer, 0, count);
    }
    byte[] hash = digest.digest(); StringBuilder text = new StringBuilder();
    for (byte b : hash) text.append(String.format(Locale.US, "%02x", b));
    return text.toString();
  }

  private void prepareApkInstallation(File apk, String requestId) {
    pendingApkInstallFile = apk;
    pendingApkInstallRequestId = requestId == null ? "" : requestId;
    if (!getPackageManager().canRequestPackageInstalls()) {
      try {
        Intent settingsIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:" + getPackageName()));
        installPermissionLauncher.launch(settingsIntent);
        JSONObject result = updateResult(true, "Enable Allow from this source for ThorVault, then return to continue installation.");
        putUpdateField(result, "operation", "install");
        putUpdateField(result, "permissionRequired", true);
        notifyUpdatePage("window.thorVaultNativeAppUpdateResult", requestId, result);
      } catch (Exception error) {
        pendingApkInstallFile = null;
        pendingApkInstallRequestId = "";
        notifyUpdatePage("window.thorVaultNativeAppUpdateResult", requestId,
            putUpdateField(updateResult(false, error.getMessage()), "operation", "install"));
      }
      return;
    }
    boolean opened = launchApkInstaller(apk);
    JSONObject result = updateResult(opened, opened
        ? "Android's installer has opened. Confirm the update there."
        : "Android's installer could not be opened. Check the update status and try again.");
    putUpdateField(result, "operation", "install");
    putUpdateField(result, "permissionRequired", false);
    notifyUpdatePage("window.thorVaultNativeAppUpdateResult", requestId, result);
  }

  private boolean apkMatchesInstalledSignature(File apk) throws Exception {
    int flags = Build.VERSION.SDK_INT >= 28
        ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
    PackageInfo installed = getPackageManager().getPackageInfo(getPackageName(), flags);
    PackageInfo candidate = getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), flags);
    if (candidate == null || !getPackageName().equals(candidate.packageName))
      throw new IllegalStateException("Downloaded APK is not a ThorVault package.");
    long candidateCode = Build.VERSION.SDK_INT >= 28 ? candidate.getLongVersionCode() : candidate.versionCode;
    if (candidateCode <= currentVersionCode())
      throw new IllegalStateException("Downloaded APK is not newer than the installed ThorVault version.");
    Set<String> installedSigners = packageSignerHashes(installed);
    Set<String> candidateSigners = packageSignerHashes(candidate);
    return !installedSigners.isEmpty() && installedSigners.equals(candidateSigners);
  }

  private Set<String> packageSignerHashes(PackageInfo info) throws Exception {
    Signature[] signatures;
    if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
      SigningInfo signing = info.signingInfo;
      signatures = signing.hasMultipleSigners()
          ? signing.getApkContentsSigners() : signing.getSigningCertificateHistory();
    } else {
      signatures = info.signatures;
    }
    Set<String> hashes = new java.util.TreeSet<>();
    if (signatures == null) return hashes;
    for (Signature signature : signatures) {
      if (signature == null) continue;
      hashes.add(sha(signature.toByteArray()));
    }
    return hashes;
  }

  private boolean launchApkInstaller(File apk) {
    try {
      if (apk == null || !apk.isFile()) throw new IllegalStateException("The verified APK file is no longer available. Check for updates again.");
      Uri contentUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", apk);
      Intent install = new Intent(Intent.ACTION_INSTALL_PACKAGE);
      install.setDataAndType(contentUri, "application/vnd.android.package-archive");
      install.putExtra(Intent.EXTRA_RETURN_RESULT, true);
      install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
      startActivity(install);
      pendingApkInstallFile = null;
      pendingApkInstallRequestId = "";
      return true;
    } catch (Exception error) {
      saveDisplayStatus("APK installer could not be opened: " + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage()));
      return false;
    }
  }

  private void clearWebCachesAndReload() {
    if (webView == null) return;
    webView.clearCache(true);
    // WebView service-worker Cache Storage is separate from WebView's HTTP cache.
    // Clear it after activating the verified bundle so stale JavaScript cannot mask
    // the newly installed interface files.
    String clearAndReload = "(async function(){try{if(window.caches){var keys=await window.caches.keys();await Promise.all(keys.map(function(key){return window.caches.delete(key);}));}}catch(e){console.warn('Could not clear old interface caches',e);}window.location.reload();})();";
    webView.evaluateJavascript(clearAndReload, null);
  }

  private File installWebUpdateBundle(File zipFile) throws Exception {
    File base = new File(getFilesDir(), "web-updates");
    File staging = new File(base, "staging");
    File current = new File(base, "current");
    File previous = new File(base, "previous");
    deleteRecursively(staging);
    if (!staging.mkdirs()) throw new IllegalStateException("Could not create the interface update staging folder.");
    String[] allowed = {"www/index.html", "www/android-bridge.js", "www/manifest.webmanifest", "www/service-worker.js", "www/icon.svg"};
    Set<String> allowSet = new HashSet<>(); Collections.addAll(allowSet, allowed);
    long expanded = 0; int files = 0; boolean hasIndex = false; boolean hasBridge = false;
    Set<String> seenFiles = new HashSet<>();
    try (ZipInputStream input = new ZipInputStream(new FileInputStream(zipFile))) {
      ZipEntry entry;
      byte[] buffer = new byte[8192];
      while ((entry = input.getNextEntry()) != null) {
        if (entry.isDirectory()) continue;
        String name = entry.getName();
        if (!allowSet.contains(name)) throw new IllegalStateException("Web update contains an unexpected file: " + name);
        if (!seenFiles.add(name)) throw new IllegalStateException("Web update contains a duplicate file: " + name);
        File target = new File(staging, name).getCanonicalFile();
        if (!target.getPath().startsWith(staging.getCanonicalPath() + File.separator)) throw new IllegalStateException("Unsafe path in web update archive.");
        File parent = target.getParentFile();
        if (!parent.exists() && !parent.mkdirs()) throw new IllegalStateException("Could not create an interface update folder.");
        try (FileOutputStream output = new FileOutputStream(target)) {
          int count; long fileBytes = 0;
          while ((count = input.read(buffer)) >= 0) {
            fileBytes += count; expanded += count;
            if (fileBytes > 12L * 1024L * 1024L || expanded > MAX_WEB_UPDATE_EXPANDED_BYTES)
              throw new IllegalStateException("Web update archive expands beyond the allowed size.");
            output.write(buffer, 0, count);
          }
          output.getFD().sync();
        }
        files++; hasIndex |= name.equals("www/index.html"); hasBridge |= name.equals("www/android-bridge.js");
      }
    }
    if (files != allowSet.size() || !hasIndex || !hasBridge) throw new IllegalStateException("Web update archive is incomplete.");
    deleteRecursively(previous);
    if (current.exists() && !current.renameTo(previous)) throw new IllegalStateException("Could not preserve the previous interface update.");
    if (!staging.renameTo(current)) {
      if (previous.exists()) previous.renameTo(current);
      throw new IllegalStateException("Could not activate the verified interface update.");
    }
    deleteRecursively(previous);
    return current;
  }

  private void deleteRecursively(File file) {
    if (file == null || !file.exists()) return;
    if (file.isDirectory()) {
      File[] children = file.listFiles();
      if (children != null) for (File child : children) deleteRecursively(child);
    }
    try { file.delete(); } catch (Exception ignored) {}
  }

  private String scanGamesJson(String selectedUrisJson, ScanRun suppliedRun) {
    ScanRun run = suppliedRun == null ? new ScanRun() : suppliedRun;
    try {
      List<String> selected = new ArrayList<>();
      if (selectedUrisJson == null || selectedUrisJson.trim().isEmpty()) {
        selected.addAll(getStoredGameTreeUris());
      } else {
        JSONArray requested = new JSONArray(selectedUrisJson);
        Set<String> allowed = new HashSet<>(getStoredGameTreeUris());
        for (int i = 0; i < requested.length(); i++) {
          String uri = requested.optString(i, "");
          if (!uri.isEmpty() && allowed.contains(uri) && !selected.contains(uri)) selected.add(uri);
        }
      }
      run.selectedUris.clear();
      run.selectedUris.addAll(selected);
      run.locationCount = selected.size();
      if (selected.isEmpty())
        return buildScanResult(run, true).put("error", "Select at least one remembered folder to scan.").toString();

      for (int i = 0; i < selected.size(); i++) {
        if (run.cancelled != null && run.cancelled.get()) break;
        String treeText = selected.get(i);
        run.locationIndex = i + 1;
        run.scannedUris.add(treeText);
        Uri treeUri = Uri.parse(treeText);
        try {
          DocumentFile root = DocumentFile.fromTreeUri(MainActivity.this, treeUri);
          run.currentLocation = root == null || root.getName() == null ? "Selected folder " + (i + 1) : root.getName();
          publishScanProgress(run, true);
          if (root == null || !root.exists() || !root.canRead()) {
            run.failedUris.add(treeText);
            run.errors.add(new JSONObject().put("uri", treeText).put("folderName", run.currentLocation)
                .put("message", "This location is unavailable or its Android permission was revoked."));
            publishScanProgress(run, true);
            continue;
          }
          ScanStats stats = new ScanStats();
          scan(root, "", 0, run.games, stats, run, treeText);
          run.maxDepth = Math.max(run.maxDepth, stats.maxDepth);
          boolean cancelled = run.cancelled != null && run.cancelled.get();
          boolean limit = stats.visited >= MAX_SCAN_VISITS || run.games.size() >= MAX_SCAN_RESULTS;
          if (limit) run.scanLimitReached = true;
          if (cancelled || limit) {
            if (!run.partialUris.contains(treeText)) run.partialUris.add(treeText);
          } else if (!run.completedUris.contains(treeText)) run.completedUris.add(treeText);
          publishScanProgress(run, true);
          if (run.games.size() >= MAX_SCAN_RESULTS) break;
        } catch (Exception error) {
          run.failedUris.add(treeText);
          run.errors.add(new JSONObject().put("uri", treeText).put("folderName", run.currentLocation)
              .put("message", error.getMessage() == null ? "Folder scan failed." : error.getMessage()));
          publishScanProgress(run, true);
        }
      }
      if (run.cancelled != null && run.cancelled.get() && run.locationIndex > 0) {
        String currentUri = selected.get(Math.min(run.locationIndex - 1, selected.size() - 1));
        if (run.scannedUris.contains(currentUri) && !run.completedUris.contains(currentUri) &&
            !run.failedUris.contains(currentUri) && !run.partialUris.contains(currentUri)) run.partialUris.add(currentUri);
      }
      return buildScanResult(run, true).toString();
    } catch (Exception error) { return failure(error); }
  }

  private JSONObject buildScanResult(ScanRun run, boolean done) {
    try {
      JSONObject status = new JSONObject(folderStatusJson());
      JSONArray selected = new JSONArray();
      JSONArray scanned = new JSONArray();
      JSONArray completed = new JSONArray();
      JSONArray failed = new JSONArray();
      JSONArray partial = new JSONArray();
      JSONArray errors = new JSONArray();
      for (String item : run.selectedUris) selected.put(item);
      for (String item : run.scannedUris) scanned.put(item);
      for (String item : run.completedUris) completed.put(item);
      for (String item : run.failedUris) failed.put(item);
      for (String item : run.partialUris) partial.put(item);
      for (JSONObject item : run.errors) errors.put(item);
      return new JSONObject().put("ok", true).put("done", done)
          .put("cancelled", run.cancelled != null && run.cancelled.get())
          .put("folderStatus", status).put("locations", status.optJSONArray("locations"))
          .put("folderUri", status.opt("folderUri")).put("folderName", status.opt("folderName"))
          .put("persistedRead", status.optBoolean("persistedRead", false))
          .put("persistedWrite", status.optBoolean("persistedWrite", false))
          .put("readable", status.optBoolean("readable", false)).put("writable", status.optBoolean("writable", false))
          .put("permissionMode", status.optString("permissionMode", "none"))
          .put("games", new JSONArray(run.games)).put("selectedUris", selected).put("scannedUris", scanned)
          .put("completedUris", completed).put("failedUris", failed).put("partialUris", partial).put("errors", errors)
          .put("currentLocation", run.currentLocation).put("locationIndex", run.locationIndex)
          .put("locationCount", run.locationCount).put("visitedCount", run.totalVisited)
          .put("ignoredCount", run.totalIgnored).put("maxDepthReached", run.maxDepth)
          .put("scanLimitReached", run.scanLimitReached).put("fingerprintBytes", run.fingerprintBytes);
    } catch (Exception ignored) {
      JSONObject fallback = new JSONObject();
      try { fallback.put("ok", false).put("error", "Could not build scan result."); } catch (Exception ignoredAgain) {}
      return fallback;
    }
  }

  private void publishScanProgress(ScanRun run, boolean force) {
    if (run == null || run.requestId.isEmpty() || webView == null) return;
    long now = System.currentTimeMillis();
    if (!force && now - run.lastProgressAt < 1000 && run.totalVisited - run.lastProgressVisits < 1000) return;
    run.lastProgressAt = now;
    run.lastProgressVisits = run.totalVisited;
    String payload = buildScanResult(run, false).toString();
    webView.post(() -> webView.evaluateJavascript(
        "if(window.thorVaultNativeScanProgress){window.thorVaultNativeScanProgress(" +
        JSONObject.quote(run.requestId) + "," + JSONObject.quote(payload) + ");}", null
    ));
  }

  private void scan(DocumentFile dir, String path, int depth, List<JSONObject> out,
      ScanStats stats, ScanRun run, String treeUri) throws Exception {
    if ((run.cancelled != null && run.cancelled.get()) || depth > MAX_SCAN_DEPTH ||
        stats.visited >= MAX_SCAN_VISITS || out.size() >= MAX_SCAN_RESULTS) return;
    stats.maxDepth = Math.max(stats.maxDepth, depth);
    DocumentFile[] children = dir.listFiles();
    List<DocumentFile> directories = new ArrayList<>();
    List<DocumentFile> files = new ArrayList<>();
    for (DocumentFile child : children) {
      if (child.isDirectory()) directories.add(child); else files.add(child);
    }
    Collections.sort(directories, new Comparator<DocumentFile>() {
      @Override public int compare(DocumentFile left, DocumentFile right) {
        String leftName = left.getName() == null ? "" : left.getName();
        String rightName = right.getName() == null ? "" : right.getName();
        return Integer.compare(directoryPriority(leftName, path), directoryPriority(rightName, path));
      }
    });
    for (DocumentFile file : files) {
      if ((run.cancelled != null && run.cancelled.get()) || stats.visited >= MAX_SCAN_VISITS || out.size() >= MAX_SCAN_RESULTS) return;
      stats.visited++;
      run.totalVisited++;
      String name = file.getName() == null ? "unnamed" : file.getName();
      String relative = path.isEmpty() ? name : path + "/" + name;
      String identificationPath = (run.currentLocation == null || run.currentLocation.isEmpty() ? "" : run.currentLocation + "/") + relative;
      long size = file.length();
      if (looksLikeSave(name, size, identificationPath)) {
        JSONObject candidate = new JSONObject().put("uri", file.getUri().toString()).put("treeUri", treeUri)
            .put("rootName", run.currentLocation).put("name", name).put("relativePath", relative)
            .put("displayPath", identificationPath).put("size", size).put("lastModified", file.lastModified())
            .put("kind", classify(name, identificationPath)).put("label", saveLabel(name, identificationPath))
            .put("emulator", detectEmulator(name, identificationPath)).put("system", detectSystem(name, size, identificationPath))
            .put("detectedGame", detectGame(name, identificationPath)).put("confidence", saveConfidence(name, identificationPath));
        if (size > 0 && size <= MAX_SCAN_HASH_FILE_BYTES && run.fingerprintBytes + size <= MAX_SCAN_FINGERPRINT_BYTES) {
          run.fingerprintBytes += size;
          try { candidate.put("sha256", sha(read(file.getUri()))).put("fingerprintStatus", "verified"); }
          catch (Exception fingerprintError) { candidate.put("fingerprintStatus", "unavailable"); }
        } else candidate.put("fingerprintStatus", "skipped-size-or-budget");
        out.add(candidate);
      } else { stats.ignored++; run.totalIgnored++; }
      publishScanProgress(run, false);
    }
    for (DocumentFile directory : directories) {
      if ((run.cancelled != null && run.cancelled.get()) || stats.visited >= MAX_SCAN_VISITS || out.size() >= MAX_SCAN_RESULTS) return;
      String name = directory.getName() == null ? "unnamed" : directory.getName();
      if (isIgnoredDirectory(name)) { stats.ignored++; run.totalIgnored++; continue; }
      stats.visited++;
      run.totalVisited++;
      String relative = path.isEmpty() ? name : path + "/" + name;
      publishScanProgress(run, false);
      scan(directory, relative, depth + 1, out, stats, run, treeUri);
    }
  }

  private static boolean isIgnoredDirectory(String name) {
    String value = name == null ? "" : name.toLowerCase(Locale.ROOT);
    return value.equals("thorvault backups") || value.equals("cache") || value.equals("caches") ||
        value.equals("shadercache") || value.equals("shader cache") || value.equals("states") ||
        value.equals("savestates") || value.equals("save states") || value.equals("screenshots") ||
        value.equals("thumbnails") || value.equals("covers") || value.equals("artwork") ||
        value.equals("cheats") || value.equals("logs") || value.equals("crash reports") || value.equals(".git");
  }

  private static int directoryPriority(String name, String parentPath) {
    String value = (parentPath + "/" + name).toLowerCase(Locale.ROOT);
    if (value.contains("nintendo 3ds") || value.contains("/title") || value.contains("/data") || value.contains("/sdmc") || value.contains("/users")) return 0;
    if (value.contains("ryujinx") || value.contains("eden") || value.contains("yuzu") || value.contains("citron") ||
        value.contains("azahar") || value.contains("citra") || value.contains("melonds") || value.contains("/saves") || value.contains("/save")) return 1;
    if (value.contains("/3ds") || value.contains("/nds") || value.contains("/gba")) return 2;
    return 5;
  }

  private static boolean looksLikeSave(String name, long size, String relativePath) {
    if (size < 16 * 1024 || size > MAX_FILE) return false;
    String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
    String p = relativePath == null ? "" : relativePath.toLowerCase(Locale.ROOT);
    if (n.endsWith(".bak") || n.endsWith(".backup") || n.endsWith(".old") ||
        n.endsWith(".tmp") || n.endsWith(".state") || n.endsWith(".savestate")) return false;

    boolean candidate = false;
    if (n.equals("main")) {
      // Switch emulator save files are commonly named only "main". When the
      // user picks the per-game folder itself, the emulator name and the
      // literal /save/ segment may be above the selected SAF root. Do not
      // reject a recognised Pokémon title-ID/game-name path before detectGame
      // gets a chance to identify it.
      candidate = detectGame(name, relativePath) != null ||
          p.contains("/title/") || p.contains("/save/") || p.contains("/saves/") ||
          p.contains("azahar") || p.contains("citra") || p.contains("nintendo 3ds") ||
          p.contains("melonds") || p.contains("melon ds") || p.contains("00040000") ||
          p.contains("00000001") || p.contains("sdmc") || p.contains("ryujinx") ||
          p.contains("eden") || p.contains("yuzu") || p.contains("citron");
    } else if (n.endsWith(".sav") || n.endsWith(".dsv") || n.endsWith(".srm")) {
      candidate = true;
    } else {
      boolean saveNamed = n.equals("save.dat") || n.equals("savedata.dat") || n.equals("main.dat") ||
          n.equals("save.bin") || n.equals("savedata.bin") || n.equals("main.bin") || n.equals("pokemon.sav");
      boolean savePath = (p.contains("/save/") || p.contains("/saves/") || p.contains("/battery/")) &&
          (n.contains("save") || n.startsWith("main.") || n.endsWith(".bin") || n.endsWith(".dat"));
      candidate = saveNamed || savePath;
    }

    // This app is a Pokémon save manager, not a general emulator save browser.
    // A candidate must be associated with a known supported Pokémon game, either
    // by its 3DS title ID or by a recognisable game name in its file/folder path.
    return candidate && detectGame(name, relativePath) != null;
  }

  private static String detectEmulator(String name, String path) {
    String p = ((path == null ? "" : path) + "/" + (name == null ? "" : name)).toLowerCase(Locale.ROOT);
    if (p.contains("azahar") || p.contains("citra") || p.contains("nintendo 3ds") || p.contains("/title/00040000/") || p.contains("sdmc")) return "Azahar / Citra";
    if (p.contains("melonds") || p.contains("melon ds")) return "melonDS";
    if (p.contains("desmume")) return "DeSmuME";
    if (p.contains("drastic")) return "DraStic";
    if (p.contains("mgba") || p.contains("m-gba")) return "mGBA";
    if (p.contains("retroarch") || p.endsWith(".srm")) return "RetroArch-compatible";
    if (p.contains("myboy") || p.contains("my boy")) return "My Boy!";
    if (p.contains("pizzaboy") || p.contains("pizza boy")) return "Pizza Boy";
    if (p.contains("john gba") || p.contains("johngba")) return "John GBA";
    if (p.contains("visualboyadvance") || p.contains("visual boy advance")) return "VisualBoyAdvance";
    if (p.contains("ryujinx")) return "Ryujinx";
    if (p.contains("eden")) return "Eden";
    if (p.contains("yuzu")) return "yuzu-compatible";
    if (p.contains("citron")) return "Citron";
    return "Unknown / exported save";
  }

  private static String detectSystem(String name, long size, String path) {
    String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
    String p = path == null ? "" : path.toLowerCase(Locale.ROOT);
    if (n.equals("main") && (p.contains("nintendo 3ds") || p.contains("azahar") || p.contains("citra") || p.contains("/title/00040000/") || p.contains("00040000") || p.contains("sdmc"))) return "Nintendo 3DS";
    if (p.contains("ryujinx") || p.contains("eden") || p.contains("yuzu") || p.contains("citron") ||
        p.contains("010003f003a34000") || p.contains("0100187003a36000") ||
        p.contains("0100abf008968000") || p.contains("01008db008c2c000") ||
        p.contains("0100000011d90000") || p.contains("010018e011d92000") ||
        p.contains("01001f5010dfa000") || p.contains("0100f43008c44000") ||
        p.contains("0100a3d008c5c000") || p.contains("01008f6008c5e000")) return "Nintendo Switch";
    String game = detectGame(name, path);
    if (game != null) {
      if (game.equals("Pokémon Red") || game.equals("Pokémon Blue") || game.equals("Pokémon Yellow") ||
          game.equals("Pokémon Gold") || game.equals("Pokémon Silver") || game.equals("Pokémon Crystal")) return "Game Boy / Game Boy Color";
      if (game.equals("Pokémon Ruby") || game.equals("Pokémon Sapphire") || game.equals("Pokémon Emerald") ||
          game.equals("Pokémon FireRed") || game.equals("Pokémon LeafGreen")) return "Game Boy Advance";
      if (game.equals("Pokémon Diamond") || game.equals("Pokémon Pearl") || game.equals("Pokémon Platinum") ||
          game.equals("Pokémon HeartGold") || game.equals("Pokémon SoulSilver") ||
          game.equals("Pokémon Black") || game.equals("Pokémon White") || game.equals("Pokémon Black 2") || game.equals("Pokémon White 2")) return "Nintendo DS";
      if (game.equals("Pokémon X") || game.equals("Pokémon Y") || game.equals("Pokémon Omega Ruby") ||
          game.equals("Pokémon Alpha Sapphire") || game.equals("Pokémon Sun") || game.equals("Pokémon Moon") ||
          game.equals("Pokémon Ultra Sun") || game.equals("Pokémon Ultra Moon")) return "Nintendo 3DS";
      if (game.contains("Let's Go") || game.contains("Sword") || game.contains("Shield") ||
          game.contains("Brilliant Diamond") || game.contains("Shining Pearl") || game.contains("Legends") ||
          game.contains("Scarlet") || game.contains("Violet")) return "Nintendo Switch";
    }
    if (p.contains("/3ds/") || p.contains("/3ds saves/")) return "Nintendo 3DS";
    if (p.contains("/nds/") || p.contains("/ds/") || p.contains("melonds") || p.contains("drastic") || p.contains("desmume")) return "Nintendo DS";
    if (p.contains("/gba/") || p.contains("game boy advance") || p.contains("gameboyadvance") || p.contains("mgba") || p.contains("myboy") || p.contains("pizzaboy")) return "Game Boy Advance";
    if (n.endsWith(".srm")) return "RetroArch battery save (system inferred from path)";
    if (n.endsWith(".dsv")) return "Nintendo DS";
    if (n.endsWith(".sav") && (size == 32768 || size == 65536 || size == 131072)) return "Likely GBA (size-based hint)";
    if (n.endsWith(".sav")) return "GBA / Nintendo DS / exported save";
    return "Unknown system";
  }

  private static String detectGame(String name, String path) {
    String p = ((path == null ? "" : path) + "/" + (name == null ? "" : name)).toLowerCase(Locale.ROOT);

    // In Nintendo 3DS user save-data paths, the low title-ID portion appears
    // below title/00040000/. Match the stable game-family prefix so regional
    // variants that differ in the final byte are recognised as the same game.
    String[][] titleIds = {
      // Nintendo 3DS title-ID suffixes.
      {"00055d", "Pokémon X"}, {"00055e", "Pokémon Y"},
      {"0011c4", "Pokémon Omega Ruby"}, {"0011c5", "Pokémon Alpha Sapphire"},
      {"001648", "Pokémon Sun"}, {"00175e", "Pokémon Moon"},
      {"001b50", "Pokémon Ultra Sun"}, {"001b51", "Pokémon Ultra Moon"},
      // Nintendo Switch application title IDs (base IDs; update IDs retain the prefix).
      {"010003f003a34000", "Pokémon: Let's Go, Pikachu!"},
      {"0100187003a36000", "Pokémon: Let's Go, Eevee!"},
      {"0100abf008968800", "Pokémon Sword"}, // Sword update title ID
      {"0100abf008968000", "Pokémon Sword"},
      {"01008db008c2c800", "Pokémon Shield"}, // Shield update title ID
      {"01008db008c2c000", "Pokémon Shield"},
      {"0100000011d90000", "Pokémon Brilliant Diamond"},
      {"010018e011d92000", "Pokémon Shining Pearl"},
      {"01001f5010dfa800", "Pokémon Legends: Arceus"}, // Legends: Arceus update title ID
      {"01001f5010dfa000", "Pokémon Legends: Arceus"},
      {"0100a3d008c5c000", "Pokémon Scarlet"},
      {"01008f6008c5e000", "Pokémon Violet"},
      {"0100f43008c44800", "Pokémon Legends: Z-A"}, // Legends: Z-A update title ID
      {"0100f43008c44000", "Pokémon Legends: Z-A"}
    };
    for (String[] entry : titleIds) {
      if (p.contains(entry[0])) return entry[1];
    }

    // Normalise accents and punctuation in emulator filenames and parent folders.
    String normalized = p.replace("é", "e").replace("è", "e")
        .replaceAll("[^a-z0-9]+", " ").trim().replaceAll("\\s+", " ");
    String[][] phrases = {
      {"legends z a", "Pokémon Legends: Z-A"}, {"legends za", "Pokémon Legends: Z-A"}, {"pokemon z a", "Pokémon Legends: Z-A"}, {"pokemon za", "Pokémon Legends: Z-A"},
      {"legends arceus", "Pokémon Legends: Arceus"}, {"pokemon arceus", "Pokémon Legends: Arceus"},
      {"brilliant diamond", "Pokémon Brilliant Diamond"}, {"shining pearl", "Pokémon Shining Pearl"},
      {"pokemon sword", "Pokémon Sword"}, {"pokemon shield", "Pokémon Shield"},
      {"pokemon scarlet", "Pokémon Scarlet"}, {"pokemon violet", "Pokémon Violet"},
      {"lets go pikachu", "Pokémon: Let's Go, Pikachu!"}, {"let s go pikachu", "Pokémon: Let's Go, Pikachu!"},
      {"lets go eevee", "Pokémon: Let's Go, Eevee!"}, {"let s go eevee", "Pokémon: Let's Go, Eevee!"},
      {"omega ruby", "Pokémon Omega Ruby"}, {"alpha sapphire", "Pokémon Alpha Sapphire"},
      {"ultra sun", "Pokémon Ultra Sun"}, {"ultra moon", "Pokémon Ultra Moon"},
      {"heartgold", "Pokémon HeartGold"}, {"heart gold", "Pokémon HeartGold"},
      {"soulsilver", "Pokémon SoulSilver"}, {"soul silver", "Pokémon SoulSilver"},
      {"leafgreen", "Pokémon LeafGreen"}, {"leaf green", "Pokémon LeafGreen"},
      {"firered", "Pokémon FireRed"}, {"fire red", "Pokémon FireRed"},
      {"pokemon black 2", "Pokémon Black 2"}, {"black 2", "Pokémon Black 2"},
      {"pokemon white 2", "Pokémon White 2"}, {"white 2", "Pokémon White 2"},
      {"platinum", "Pokémon Platinum"}, {"pokemon diamond", "Pokémon Diamond"},
      {"pokemon pearl", "Pokémon Pearl"}, {"pokemon black", "Pokémon Black"},
      {"pokemon white", "Pokémon White"}, {"pokemon emerald", "Pokémon Emerald"},
      {"pokemon sapphire", "Pokémon Sapphire"}, {"pokemon ruby", "Pokémon Ruby"},
      {"pokemon yellow", "Pokémon Yellow"}, {"pokemon red", "Pokémon Red"},
      {"pokemon blue", "Pokémon Blue"}, {"pokemon crystal", "Pokémon Crystal"},
      {"pokemon gold", "Pokémon Gold"}, {"pokemon silver", "Pokémon Silver"},
      {"pokemon x", "Pokémon X"}, {"pokemon y", "Pokémon Y"},
      {"pokemon sun", "Pokémon Sun"}, {"pokemon moon", "Pokémon Moon"}
    };
    for (String[] entry : phrases) {
      if (normalized.contains(entry[0])) return entry[1];
    }

    // Some Android emulator exports use a short per-game folder name. Match
    // only a whole path component (not arbitrary words in a long path) to
    // avoid classifying unrelated saves such as Sword Art Online.
    String[] segments = p.split("/");
    for (String segment : segments) {
      String folder = segment.replaceAll("[^a-z0-9]+", " ").trim().replaceAll("\\s+", " ");
      if (folder.equals("sword")) return "Pokémon Sword";
      if (folder.equals("shield")) return "Pokémon Shield";
      if (folder.equals("arceus") || folder.equals("legends arceus")) return "Pokémon Legends: Arceus";
      if (folder.equals("legends za") || folder.equals("legends z a")) return "Pokémon Legends: Z-A";
    }
    return null;
  }

  private static boolean isSwitchPokemonGame(String game) {
    if (game == null) return false;
    return game.contains("Let's Go") || game.contains("Sword") || game.contains("Shield") ||
        game.contains("Brilliant Diamond") || game.contains("Shining Pearl") ||
        game.contains("Legends") || game.contains("Scarlet") || game.contains("Violet");
  }

  private static String saveConfidence(String name, String path) {
    String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
    String p = path == null ? "" : path.toLowerCase(Locale.ROOT);
    if (n.endsWith(".sav") || n.endsWith(".dsv") || n.endsWith(".srm")) return "high";
    if (n.equals("main") && isSwitchPokemonGame(detectGame(name, path))) return "high";
    if (n.equals("main") && (p.contains("/title/00040000/") || p.contains("nintendo 3ds") || p.contains("azahar") || p.contains("citra") || p.contains("00040000") ||
        p.contains("ryujinx") || p.contains("eden") || p.contains("yuzu") || p.contains("citron") ||
        p.contains("010003f003a34000") || p.contains("0100187003a36000") || p.contains("0100abf008968000") ||
        p.contains("01008db008c2c000") || p.contains("0100000011d90000") || p.contains("010018e011d92000") ||
        p.contains("01001f5010dfa000") || p.contains("0100f43008c44000") || p.contains("0100a3d008c5c000") || p.contains("01008f6008c5e000"))) return "high";
    if (n.equals("save.dat") || n.equals("savedata.dat") || n.equals("main.dat") || n.equals("save.bin") || n.equals("savedata.bin") || n.equals("main.bin")) return "medium";
    return "possible";
  }

  private static String classify(String name, String path) {
    String n = name.toLowerCase(Locale.ROOT);
    String p = path.toLowerCase(Locale.ROOT);
    if (n.equals("main") && isSwitchPokemonGame(detectGame(name, path))) return "Nintendo Switch active main";
    if (n.equals("main") && (p.contains("azahar") || p.contains("citra") || p.contains("nintendo 3ds") || p.contains("/title/00040000/") || p.contains("00040000"))) return "Nintendo 3DS active main";
    if (n.equals("main") && (p.contains("ryujinx") || p.contains("eden") || p.contains("yuzu") || p.contains("citron") ||
        p.contains("010003f003a34000") || p.contains("0100187003a36000") || p.contains("0100abf008968000") ||
        p.contains("01008db008c2c000") || p.contains("0100000011d90000") || p.contains("010018e011d92000") ||
        p.contains("01001f5010dfa000") || p.contains("0100f43008c44000") || p.contains("0100a3d008c5c000") || p.contains("01008f6008c5e000"))) return "Nintendo Switch active main";
    if (n.endsWith(".dsv")) return "Nintendo DS battery save (.dsv)";
    if (n.endsWith(".srm")) return "RetroArch battery save (.srm)";
    if (n.endsWith(".sav")) return "Battery save (.sav)";
    if (n.endsWith(".dat")) return "Named save data (.dat)";
    if (n.endsWith(".bin")) return "Save-path binary candidate (.bin)";
    return "Possible emulator save";
  }

  private static String saveLabel(String name, String path) {
    String lowerPath = path.toLowerCase(Locale.ROOT);
    if (name.equalsIgnoreCase("main") && isSwitchPokemonGame(detectGame(name, path))) return "Nintendo Switch main";
    if (name.equalsIgnoreCase("main") && (lowerPath.contains("/title/00040000/") || lowerPath.contains("00040000"))) return "Nintendo 3DS main";
    if (name.equalsIgnoreCase("main") && (lowerPath.contains("ryujinx") || lowerPath.contains("eden") || lowerPath.contains("yuzu") || lowerPath.contains("citron") ||
        lowerPath.contains("010003f003a34000") || lowerPath.contains("0100187003a36000") || lowerPath.contains("0100abf008968000") ||
        lowerPath.contains("01008db008c2c000") || lowerPath.contains("0100000011d90000") || lowerPath.contains("010018e011d92000") ||
        lowerPath.contains("01001f5010dfa000") || lowerPath.contains("0100f43008c44000") || lowerPath.contains("0100a3d008c5c000") || lowerPath.contains("01008f6008c5e000"))) return "Nintendo Switch main";
    return name;
  }

  private Uri findTreeForDocument(Uri documentUri) {
    if (documentUri == null) return null;
    String targetTreeId = "";
    try { targetTreeId = DocumentsContract.getTreeDocumentId(documentUri); } catch (Exception ignored) {}
    String targetText = documentUri.toString();
    Uri best = null;
    int bestLength = -1;
    for (String location : getStoredGameTreeUris()) {
      try {
        Uri tree = Uri.parse(location);
        String treeId = DocumentsContract.getTreeDocumentId(tree);
        boolean matches = !targetTreeId.isEmpty() && targetTreeId.equals(treeId);
        if (!matches) matches = targetText.startsWith(location + "/document/") || targetText.equals(location);
        if (matches && location.length() > bestLength) { best = tree; bestLength = location.length(); }
      } catch (Exception ignored) {}
    }
    return best;
  }

  private BackupRecord createVerifiedBackup(DocumentFile backups, Uri target, byte[] contents, String kind) throws Exception {
    String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(new Date());
    String safeTargetName = name(target).replaceAll("[^A-Za-z0-9._-]+", "-");
    String unique = UUID.randomUUID().toString().substring(0, 8);
    String backupName = stamp + "-" + safeTargetName + "-" + unique + ".bak";
    DocumentFile backup = backups.createFile("application/octet-stream", backupName);
    if (backup == null) throw new IllegalStateException("Could not create backup " + backupName + ".");
    String expectedSha = sha(contents);
    byte[] check;
    String actualSha;
    try {
      write(backup.getUri(), contents);
      check = read(backup.getUri());
      actualSha = sha(check);
      if (check.length != contents.length || !expectedSha.equals(actualSha))
        throw new IllegalStateException("Backup bytes failed length or SHA-256 verification.");
    } catch (Exception backupError) {
      try { backup.delete(); } catch (Exception ignored) {}
      throw new IllegalStateException("Backup verification failed. The active save was not modified.", backupError);
    }
    String manifestName = backupName + ".json";
    DocumentFile manifest = backups.createFile("application/json", manifestName);
    if (manifest == null) throw new IllegalStateException("The backup data is verified but its manifest could not be created. No save changes were applied; keep " + backupName + ".");
    JSONObject metadata = new JSONObject().put("format", "ThorVaultBackup").put("formatVersion", 1)
        .put("kind", kind).put("createdAt", System.currentTimeMillis()).put("targetName", name(target))
        .put("targetUri", target.toString()).put("backupName", backupName).put("backupUri", backup.getUri().toString())
        .put("byteLength", contents.length).put("sha256", expectedSha).put("verified", true);
    try {
      write(manifest.getUri(), metadata.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
      JSONObject verify = new JSONObject(new String(read(manifest.getUri()), java.nio.charset.StandardCharsets.UTF_8));
      if (!expectedSha.equals(verify.optString("sha256", "")) || !backupName.equals(verify.optString("backupName", ""))) throw new IllegalStateException("Backup manifest verification failed.");
    } catch (Exception manifestError) {
      try { manifest.delete(); } catch (Exception ignored) {}
      throw new IllegalStateException("The backup file is verified, but its manifest could not be verified. No save changes were applied; keep " + backupName + ".", manifestError);
    }
    return new BackupRecord(backupName, backup.getUri().toString(), actualSha);
  }

  private byte[] read(Uri uri) throws Exception {
    try (InputStream in = getContentResolver().openInputStream(uri);
         ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      if (in == null) throw new IllegalStateException("Could not open file.");
      byte[] buffer = new byte[8192];
      int count, total = 0;
      while ((count = in.read(buffer)) >= 0) {
        total += count;
        if (total > MAX_FILE) throw new IllegalArgumentException("File is too large.");
        out.write(buffer, 0, count);
      }
      return out.toByteArray();
    }
  }

  private void write(Uri uri, byte[] data) throws Exception {
    try (OutputStream out = getContentResolver().openOutputStream(uri, "rwt")) {
      if (out == null) throw new IllegalStateException("Could not open file for writing.");
      out.write(data);
      out.flush();
    }
  }

  private String name(Uri uri) {
    try (android.database.Cursor c = getContentResolver().query(
        uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (c != null && c.moveToFirst()) {
        int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
        if (i >= 0) return c.getString(i);
      }
    }
    return uri.getLastPathSegment() == null ? "pokemon-save" : uri.getLastPathSegment();
  }

  private static String sha(byte[] data) throws Exception {
    byte[] hash = MessageDigest.getInstance("SHA-256").digest(data);
    StringBuilder text = new StringBuilder();
    for (byte b : hash) text.append(String.format(Locale.US, "%02x", b));
    return text.toString();
  }

  private static String failure(Exception error) {
    try { return new JSONObject().put("ok", false).put("error", error.getMessage()).toString(); }
    catch (Exception ignored) { return "{\"ok\":false,\"error\":\"Android operation failed.\"}"; }
  }
}
