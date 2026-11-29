package org.firetvcontroller.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.DigitsKeyListener;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.Switch;
import android.widget.TextView;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

public final class MainActivity extends Activity implements RemoteController.Listener {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable flushText = this::flushText;
    private RemoteController controller;
    private SharedPreferences preferences;
    private ConnectivityManager connectivity;
    private Network network;
    private ConnectivityManager.NetworkCallback networkCallback;
    private Endpoint endpoint;
    private boolean autoReconnect;
    private boolean foreground;
    private boolean powerBusy;
    private RemoteController.State state;
    private android.window.OnBackInvokedCallback writingBack;

    private LinearLayout remotePanel;
    private LinearLayout writingPanel;
    private Neon.Pad pad;
    private Button power;
    private Button status;
    private Button write;
    private Button back;
    private Button home;
    private Button menu;
    private Button done;
    private EditText editor;
    private TextView notice;
    private TextView writingNotice;

    private boolean writing;
    private boolean sending;
    private boolean finishing;
    private boolean failed;
    private int writingGeneration;
    private String acknowledged = "";

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        preferences = getSharedPreferences("remote", MODE_PRIVATE);
        endpoint = Endpoint.parse(preferences.getString("host", ""), String.valueOf(preferences.getInt("port", 5555)));
        autoReconnect = preferences.getBoolean("reconnect", true);
        connectivity = getSystemService(ConnectivityManager.class);
        controller = new RemoteController(this, this);
        createInterface();
    }

    private void createInterface() {
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Neon.BLACK);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
                view.setPadding(safe.left, safe.top, safe.right, Math.max(safe.bottom, keyboard));
                return insets;
            });
        }

        ScrollView scroll = new ScrollView(this) {
            @Override protected void onMeasure(int width, int height) {
                int screenWidth = MeasureSpec.getSize(width);
                int screenHeight = MeasureSpec.getSize(height);
                int content = Math.min(dp(440), Math.max(0, screenWidth - dp(24)));
                // Keep the pad circular and let short windows scroll when the controls need more room.
                int diameter = Math.min(content, Math.max(dp(160), screenHeight - dp(293)));
                remotePanel.getLayoutParams().width = content;
                writingPanel.getLayoutParams().width = content;
                pad.getLayoutParams().width = diameter;
                pad.getLayoutParams().height = diameter;
                if (remotePanel.getMinimumHeight() != screenHeight) remotePanel.setMinimumHeight(screenHeight);
                super.onMeasure(width, height);
            }
        };
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        FrameLayout viewport = new FrameLayout(this);
        viewport.setFocusableInTouchMode(true);
        GradientDrawable ambient = new GradientDrawable();
        ambient.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        ambient.setGradientRadius(dp(245));
        ambient.setColors(new int[]{0xff160d07, Neon.BLACK});
        viewport.setBackground(ambient);

        remotePanel = column();
        writingPanel = column();
        writingPanel.setPadding(0, dp(18), 0, dp(22));
        FrameLayout.LayoutParams remoteLayout = new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        FrameLayout.LayoutParams writingLayout = new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER);
        remoteSpace(12, 1.1f);
        remoteHeader();
        remoteSpace(18, 2.2f);
        pad = new Neon.Pad(this, controller::key);
        remotePanel.addView(pad, slot(WRAP_CONTENT, WRAP_CONTENT, 0));
        remoteSpace(18, 1.6f);
        addWritingButton();
        remoteSpace(18, 1.4f);
        addShortcuts();

        notice = label("", 12, Neon.MUTED);
        notice.setGravity(Gravity.CENTER);
        notice.setVisibility(View.GONE);
        remotePanel.addView(notice, slot(MATCH_PARENT, WRAP_CONTENT, 16));
        remoteSpace(22, .7f);

        addWritingEditor();
        writingPanel.setVisibility(View.GONE);
        viewport.addView(remotePanel, remoteLayout);
        viewport.addView(writingPanel, writingLayout);
        scroll.addView(viewport, new ScrollView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        root.addView(scroll, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        setContentView(root);
        viewport.requestFocus();
        status(RemoteController.State.UNCONFIGURED, -1);
    }

    private void remoteSpace(int minimum, float weight) {
        remotePanel.addView(new Space(this), new LinearLayout.LayoutParams(1, dp(minimum), weight));
    }

    private void remoteHeader() {
        LinearLayout header = row();
        power = roundButton(Neon.POWER, Neon.ORANGE, "Encender o poner en reposo", 22);
        power.setOnClickListener(view -> controller.power());
        header.addView(power, new LinearLayout.LayoutParams(dp(52), dp(52)));
        FrameLayout center = new FrameLayout(this);
        status = button("", 12, Neon.MINT);
        status.setTypeface(Typeface.MONOSPACE);
        status.setGravity(Gravity.CENTER);
        status.setOnClickListener(view -> {
            if (state == RemoteController.State.UNCONFIGURED) settings();
            else if (state == RemoteController.State.AUTHORIZE) authorization();
            else if (state == RemoteController.State.OFFLINE) controller.reconnect();
        });
        center.addView(status, new FrameLayout.LayoutParams(WRAP_CONTENT, dp(48), Gravity.CENTER));
        header.addView(center, new LinearLayout.LayoutParams(0, dp(52), 1));
        Button settings = roundButton(Neon.SETTINGS, Neon.COPPER, "Configuración", 23);
        settings.setOnClickListener(view -> settings());
        header.addView(settings, new LinearLayout.LayoutParams(dp(52), dp(52)));
        remotePanel.addView(header, slot(MATCH_PARENT, WRAP_CONTENT, 0));
    }

    private void addWritingButton() {
        write = button("Escribir", 16, Neon.WHITE);
        write.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        write.setPadding(dp(18), 0, dp(18), 0);
        write.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
                Neon.icon(this, Neon.KEYBOARD, Neon.AMBER, 24), null);
        write.setBackground(Neon.touch(this, Neon.ORANGE, Neon.capsule(this, 0xff13100f, 0xff67381e)));
        write.setOnClickListener(view -> beginWriting());
        remotePanel.addView(write, slot(MATCH_PARENT, dp(60), 0));
    }

    private void addShortcuts() {
        LinearLayout shortcuts = row();
        shortcuts.setGravity(Gravity.CENTER);
        back = shortcut(shortcuts, Neon.BACK, Neon.PEACH, "Atrás", RemoteSession.BACK);
        home = shortcut(shortcuts, Neon.HOME, Neon.AMBER, "Inicio", RemoteSession.HOME);
        menu = shortcut(shortcuts, Neon.MENU, Neon.ORANGE, "Menú", RemoteSession.MENU);
        remotePanel.addView(shortcuts, slot(MATCH_PARENT, WRAP_CONTENT, 0));
    }

    private Button shortcut(LinearLayout parent, int symbol, int tint, String text, int key) {
        LinearLayout column = column();
        Button button = roundButton(symbol, tint, text, 26);
        button.setOnClickListener(view -> controller.key(key));
        column.addView(button, slot(dp(69), dp(69), 0));
        TextView caption = label(text, 12, Neon.MUTED);
        caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        column.addView(caption, slot(WRAP_CONTENT, WRAP_CONTENT, 3));
        parent.addView(column, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        return button;
    }

    private void addWritingEditor() {
        writingPanel.addView(label("Escritura en la TV", 20, Neon.WHITE), slot(MATCH_PARENT, WRAP_CONTENT, 0));
        LinearLayout card = row();
        card.setPadding(dp(15), dp(4), dp(5), dp(4));
        card.setBackground(Neon.capsule(this, 0xff17110e, Neon.ORANGE));
        editor = new EditText(this);
        editor.setSingleLine(true);
        editor.setInputType(InputType.TYPE_CLASS_TEXT);
        editor.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        editor.setFilters(new InputFilter[]{new InputFilter.LengthFilter(RemoteText.LIMIT)});
        editor.setTextColor(Neon.WHITE);
        editor.setHintTextColor(Neon.MUTED);
        editor.setHint("Escribir");
        editor.setTextSize(16);
        editor.setBackground(null);
        editor.setPadding(0, 0, 0, 0);
        editor.setSelectAllOnFocus(false);
        editor.setOnEditorActionListener((view, action, event) -> {
            boolean enter = event != null && (event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    || event.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER);
            if (action == EditorInfo.IME_ACTION_DONE || enter) {
                if (event == null || event.getAction() == KeyEvent.ACTION_UP) finishWriting();
                return true;
            }
            return false;
        });
        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) {
                if (!writing || finishing || failed) return;
                main.removeCallbacks(flushText);
                main.postDelayed(flushText, 35);
            }
        });
        card.addView(editor, new LinearLayout.LayoutParams(0, dp(50), 1));

        done = button("Terminar", 14, Neon.AMBER);
        done.setBackground(Neon.touch(this, Neon.ORANGE, Neon.capsule(this, 0xff2c180d, 0xff73421f)));
        done.setOnClickListener(view -> finishWriting());
        card.addView(done, new LinearLayout.LayoutParams(WRAP_CONTENT, dp(48)));
        writingPanel.addView(card, slot(MATCH_PARENT, WRAP_CONTENT, 15));
        writingNotice = label("El texto aparece en el campo abierto en la TV.", 13, Neon.MUTED);
        writingNotice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        writingPanel.addView(writingNotice, slot(MATCH_PARENT, WRAP_CONTENT, 11));
    }

    private void beginWriting() {
        if (state != RemoteController.State.CONNECTED || writing) return;
        notice("");
        writingGeneration++;
        acknowledged = "";
        sending = false;
        finishing = false;
        failed = false;
        editor.setText("");
        editor.setEnabled(true);
        done.setEnabled(true);
        writingNotice.setText("El texto aparece en el campo abierto en la TV.");
        writing = true;
        if (Build.VERSION.SDK_INT >= 33) {
            writingBack = this::finishWriting;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, writingBack);
        }
        remotePanel.setVisibility(View.GONE);
        writingPanel.setVisibility(View.VISIBLE);
        editor.requestFocus();
        editor.post(() -> {
            if (writing && foreground) getSystemService(InputMethodManager.class).showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    private void finishWriting() {
        if (!writing || finishing) return;
        finishing = true;
        done.setEnabled(false);
        // An input method can end its composing span when focus is removed.
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(editor.getWindowToken(), 0);
        flushText();
    }

    private void flushText() {
        main.removeCallbacks(flushText);
        if (!writing || sending) return;
        if (failed || state != RemoteController.State.CONNECTED) {
            if (finishing) leaveWriting(true);
            return;
        }
        String desired = RemoteText.plain(editor.getText().toString());
        RemoteText delta = RemoteText.delta(acknowledged, desired);
        if (delta.empty()) {
            if (finishing) leaveWriting(false);
            return;
        }
        int generation = writingGeneration;
        sending = true;
        controller.text(delta, success -> {
            if (!writing || generation != writingGeneration) return;
            sending = false;
            if (success) {
                acknowledged = desired;
                flushText();
            } else {
                failWriting();
            }
        });
    }

    private void failWriting() {
        if (!writing || failed) return;
        failed = true;
        sending = false;
        main.removeCallbacks(flushText);
        if (finishing) {
            leaveWriting(true);
        } else {
            editor.setEnabled(false);
            writingNotice.setText("Se interrumpió la escritura. Revisa el texto en la TV antes de continuar.");
        }
    }

    private void leaveWriting(boolean interrupted) {
        if (!writing) return;
        main.removeCallbacks(flushText);
        writingGeneration++;
        writing = false;
        if (Build.VERSION.SDK_INT >= 33 && writingBack != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(writingBack);
            writingBack = null;
        }
        sending = false;
        finishing = false;
        acknowledged = "";
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(editor.getWindowToken(), 0);
        editor.clearFocus();
        editor.setText("");
        writingPanel.setVisibility(View.GONE);
        remotePanel.setVisibility(View.VISIBLE);
        if (interrupted) notice("Revisa el texto que quedó en la TV.");
    }

    @Override public void onBackPressed() {
        if (writing) finishWriting(); else finish();
    }

    @Override protected void onStart() {
        super.onStart();
        foreground = true;
        network = localNetwork();
        controller.start(endpoint, autoReconnect, network != null);
        networkCallback = new ConnectivityManager.NetworkCallback() {
            private void changed() {
                main.post(() -> {
                    if (!foreground || networkCallback != this) return;
                    Network next = localNetwork();
                    if (java.util.Objects.equals(network, next)) return;
                    if (network != null) controller.networkChanged(false);
                    network = next;
                    if (next != null) controller.networkChanged(true);
                });
            }

            @Override public void onAvailable(Network available) { changed(); }
            @Override public void onLost(Network lost) { changed(); }
            @Override public void onCapabilitiesChanged(Network changed, NetworkCapabilities caps) { changed(); }
        };
        connectivity.registerDefaultNetworkCallback(networkCallback);
    }

    private Network localNetwork() {
        return connectivity.getActiveNetwork();
    }

    @Override protected void onStop() {
        foreground = false;
        connectivity.unregisterNetworkCallback(networkCallback);
        networkCallback = null;
        controller.stop();
        leaveWriting(false);
        super.onStop();
    }

    @Override protected void onDestroy() {
        controller.destroy();
        super.onDestroy();
    }

    @Override public void status(RemoteController.State next, long milliseconds) {
        if (next == state) {
            if (next == RemoteController.State.CONNECTED) showLatency(milliseconds);
            return;
        }
        boolean wasConnected = state == RemoteController.State.CONNECTED;
        state = next;
        boolean connected = next == RemoteController.State.CONNECTED;
        if (writing && !connected) failWriting();
        if (wasConnected && !connected && !writing) notice("Se perdió la conexión.");
        if (!wasConnected && connected) notice("");
        if (next == RemoteController.State.CONNECTING) notice("");
        pad.setEnabled(connected);
        pad.setAlpha(connected ? 1f : .59f);
        for (View control : new View[]{write, back, home, menu}) {
            control.setEnabled(connected);
            control.setAlpha(connected ? 1f : .58f);
        }
        refreshPower();
        int color;
        String text;
        String description;
        switch (next) {
            case CONNECTED:
                text = milliseconds + " ms"; description = "Conectado. Latencia: " + text; color = Neon.MINT; break;
            case CONNECTING:
                text = "Conectando…"; description = text; color = Neon.AMBER; break;
            case AUTHORIZE:
                text = "Autoriza en TV"; description = "Autoriza en TV. Cómo autorizar"; color = Neon.AMBER; break;
            case OFFLINE:
                text = "Sin conexión"; description = "Sin conexión. Reconectar"; color = Neon.RED; break;
            default:
                text = "Configurar"; description = "Configurar conexión"; color = Neon.MUTED; break;
        }
        status.setText(text);
        status.setContentDescription(description);
        status.setTextColor(color);
        status.setPadding(dp(13), 0, dp(13), 0);
        GradientDrawable led = new GradientDrawable();
        led.setShape(GradientDrawable.OVAL);
        led.setColor(color);
        led.setStroke(dp(2), Neon.alpha(color, 145));
        led.setBounds(0, 0, dp(8), dp(8));
        status.setCompoundDrawablePadding(dp(8));
        status.setCompoundDrawablesRelative(led, null, null, null);
        boolean actionable = next != RemoteController.State.CONNECTED && next != RemoteController.State.CONNECTING;
        status.setClickable(actionable);
        status.setFocusable(true);
        status.setBackground(Neon.touch(this, color, Neon.capsule(this, 0xff0d0b09, Neon.alpha(color, 52))));
    }

    private void showLatency(long milliseconds) {
        String value = milliseconds + " ms";
        if (!value.contentEquals(status.getText())) {
            status.setText(value);
            status.setContentDescription("Conectado. Latencia: " + value);
        }
    }

    @Override public void notice(String message) {
        notice.setText(message);
        notice.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    @Override public void powerBusy(boolean busy) {
        powerBusy = busy;
        refreshPower();
    }

    private void refreshPower() {
        boolean enabled = !powerBusy && (state == RemoteController.State.CONNECTED || state == RemoteController.State.OFFLINE);
        power.setEnabled(enabled);
        power.setAlpha(enabled || powerBusy ? 1f : .58f);
        power.setSelected(powerBusy);
    }

    private void settings() {
        LinearLayout fields = column();
        fields.setPadding(dp(24), dp(8), dp(24), 0);
        EditText ip = settingField(fields, "Dirección IPv4", endpoint == null ? "" : endpoint.host);
        ip.setKeyListener(DigitsKeyListener.getInstance("0123456789."));
        ip.setRawInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText port = settingField(fields, "Puerto ADB", endpoint == null ? "5555" : String.valueOf(endpoint.port));
        port.setInputType(InputType.TYPE_CLASS_NUMBER);
        Switch retry = new Switch(this);
        retry.setText("Reconexión automática");
        retry.setTextColor(Neon.WHITE);
        retry.setChecked(autoReconnect);
        retry.setMinHeight(dp(48));
        fields.addView(retry, slot(MATCH_PARENT, WRAP_CONTENT, 8));
        TextView help = label("Conecta ambos dispositivos a la misma red. Activa la depuración ADB en la TV y acepta su aviso al conectarte.", 13, Neon.MUTED);
        fields.addView(help, slot(MATCH_PARENT, WRAP_CONTENT, 6));
        ScrollView content = new ScrollView(this);
        content.addView(fields);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Conexión")
                .setView(content)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Conectar", null)
                .create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            Endpoint target = Endpoint.parse(ip.getText().toString(), port.getText().toString());
            if (target == null) {
                Endpoint validIP = Endpoint.parse(ip.getText().toString(), "5555");
                EditText invalid = validIP == null ? ip : port;
                invalid.setError(validIP == null ? "Escribe una dirección IPv4 válida." : "Usa un puerto entre 1 y 65535.");
                invalid.requestFocus();
                return;
            }
            endpoint = target;
            autoReconnect = retry.isChecked();
            preferences.edit().putString("host", endpoint.host).putInt("port", endpoint.port)
                    .putBoolean("reconnect", autoReconnect).apply();
            dialog.dismiss();
            controller.configure(endpoint, autoReconnect);
        });
    }

    private EditText settingField(LinearLayout fields, String text, String value) {
        EditText edit = new EditText(this);
        edit.setId(View.generateViewId());
        TextView title = label(text, 13, Neon.MUTED);
        title.setLabelFor(edit.getId());
        fields.addView(title, slot(MATCH_PARENT, WRAP_CONTENT, 9));
        edit.setSingleLine(true);
        edit.setText(value);
        edit.setTextColor(Neon.WHITE);
        edit.setTextSize(16);
        edit.setSelectAllOnFocus(true);
        edit.setMinHeight(dp(48));
        fields.addView(edit, slot(MATCH_PARENT, WRAP_CONTENT, 0));
        return edit;
    }

    private void authorization() {
        new AlertDialog.Builder(this).setTitle("Autoriza el mando en la TV")
                .setMessage("Con el mando físico, acepta «¿Permitir depuración USB?» en la pantalla de la TV. Puedes marcar «Permitir siempre» para conservar la autorización.")
                .setPositiveButton("Entendido", null)
                .show();
    }

    private Button roundButton(int symbol, int color, String name, int iconSize) {
        Button result = Neon.iconButton(this, symbol, color, name, iconSize);
        result.setBackground(Neon.round(this, color, 60));
        return result;
    }

    private Button button(String text, float size, int color) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(color);
        button.setTextSize(size);
        button.setAllCaps(false);
        button.setLetterSpacing(0);
        button.setGravity(Gravity.CENTER);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setMinWidth(0);
        button.setMinHeight(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(16), 0, dp(16), 0);
        button.setStateListAnimator(null);
        return button;
    }

    private TextView label(String text, float size, int color) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(color);
        return label;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        layout.setClipChildren(false);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        layout.setClipChildren(false);
        return layout;
    }

    private LinearLayout.LayoutParams slot(int width, int height, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.topMargin = dp(top);
        return params;
    }

    private int dp(float value) { return Neon.dp(this, value); }
}
