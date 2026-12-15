package com.anwesh.wifilogin;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

public final class MainActivity extends Activity {
    private static final int BACKGROUND = Color.rgb(16, 24, 21);
    private static final int PANEL = Color.rgb(29, 43, 37);
    private static final int ACCENT = Color.rgb(138, 231, 196);
    private static final int SECONDARY = Color.rgb(192, 208, 200);
    private static final int LOCATION_REQUEST = 1;

    private ProfileStore store;
    private List<Profile> profiles;
    private LinearLayout root;
    private TextView status;
    private Spinner saved;
    private Spinner match;
    private EditText pattern;
    private EditText portal;
    private EditText username;
    private EditText password;
    private Button toggle;
    private Button check;
    private Button save;
    private Button delete;
    private boolean storageAvailable = true;
    private final Runnable refresh = this::refreshStatus;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        store = new ProfileStore(this);
        try {
            profiles = store.load();
        } catch (Exception failure) {
            storageAvailable = false;
            profiles = new ArrayList<>();
        }
        build();
        updateProfiles(profiles.isEmpty() ? 0 : 1);
        if (!storageAvailable) message("Saved profiles could not be opened.");
    }

    private void build() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setFillViewport(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        if (Build.VERSION.SDK_INT >= 35) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                var bars = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout());
                var keyboard = insets.getInsets(android.view.WindowInsets.Type.ime());
                root.setPadding(dp(24) + bars.left, dp(24) + bars.top,
                        dp(24) + bars.right, dp(24) + Math.max(bars.bottom, keyboard.bottom));
                return insets;
            });
        }
        root.setPadding(dp(24), dp(24), dp(24), dp(24));
        scroll.addView(root);
        setContentView(scroll);

        label(root, "WiPass", 30, Color.WHITE, true);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setBackground(background(PANEL));
        row(root, card, 15);
        status = label(card, "Monitoring is off.", 16, ACCENT, true);
        toggle = button(card, "Start monitoring", this::toggleMonitor);
        check = button(card, "Check now", () ->
                startService(new Intent(this, MonitorService.class).setAction(MonitorService.CHECK)));

        TextView heading = label(root, "Wi‑Fi profiles", 22, Color.WHITE, true);
        ((LinearLayout.LayoutParams) heading.getLayoutParams()).topMargin = dp(20);
        label(root, "Join the Wi‑Fi in Android, then save the portal page and your account below.", 14, SECONDARY, false);

        saved = new Spinner(this);
        row(root, saved, 8);
        saved.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View item, int position, long id) {
                fill(position);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        label(root, "Wi‑Fi name match", 14, SECONDARY, true);
        match = new Spinner(this);
        row(root, match, 0);
        List<String> choices = new ArrayList<>();
        for (Profile.Match mode : Profile.Match.values()) choices.add(mode.label);
        match.setAdapter(adapter(choices));

        pattern = field("Wi‑Fi name or pattern", "e.g. Guest-", InputType.TYPE_CLASS_TEXT);
        portal = field("Trusted portal page", "https://login.example.org/", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        username = field("Portal username", "", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        password = field("Portal password", "", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        save = button(root, "Save profile", this::saveProfile);
        delete = button(root, "Delete profile", () -> new AlertDialog.Builder(this)
                .setMessage("Delete this Wi‑Fi profile?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (dialog, which) -> deleteProfile()).show());
        button(root, "Open Wi‑Fi settings", () -> startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)));
    }

    private void toggleMonitor() {
        if (MonitorService.running) {
            stopService(new Intent(this, MonitorService.class));
        } else if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            new AlertDialog.Builder(this)
                    .setMessage("Android uses precise location permission to reveal the Wi‑Fi name. The app uses the name to select a saved profile.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Continue", (dialog, choice) ->
                            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION}, LOCATION_REQUEST))
                    .show();
        } else {
            startMonitor();
        }
    }

    private void startMonitor() {
        if (!getSystemService(LocationManager.class).isLocationEnabled()) {
            new AlertDialog.Builder(this)
                    .setMessage("Turn on Location so Android can reveal the Wi‑Fi name.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Open settings", (dialog, which) ->
                            startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
                    .show();
            return;
        }
        try {
            startForegroundService(new Intent(this, MonitorService.class));
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    && !getPreferences(MODE_PRIVATE).getBoolean("asked_notifications", false)) {
                getPreferences(MODE_PRIVATE).edit().putBoolean("asked_notifications", true).apply();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
            }
        } catch (RuntimeException failure) {
            message("Android could not start monitoring. Check the app permissions and try again.");
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != LOCATION_REQUEST) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            startMonitor();
        } else {
            message("Grant precise location in app permissions to match Wi‑Fi names.");
        }
    }

    private void saveProfile() {
        Profile profile;
        try {
            URI url;
            try {
                url = URI.create(portal.getText().toString().trim());
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException("Enter a valid HTTPS portal page URL.");
            }
            profile = new Profile(Profile.Match.values()[match.getSelectedItemPosition()],
                    pattern.getText().toString().trim(), url, username.getText().toString().trim(),
                    password.getText().toString());
        } catch (IllegalArgumentException invalid) {
            message(invalid.getMessage());
            return;
        }

        int index = saved.getSelectedItemPosition() - 1;
        for (int i = 0; i < profiles.size(); i++) {
            Profile existing = profiles.get(i);
            if (i != index && existing.match() == profile.match() && existing.pattern().equals(profile.pattern())) {
                message("A profile already uses this Wi‑Fi name rule.");
                return;
            }
        }
        List<Profile> updated = new ArrayList<>(profiles);
        if (index < 0) {
            index = updated.size();
            updated.add(profile);
        } else {
            updated.set(index, profile);
        }
        if (persist(updated, index + 1)) message("Profile saved.");
    }

    private void deleteProfile() {
        int index = saved.getSelectedItemPosition() - 1;
        if (index < 0 || index >= profiles.size()) return;
        List<Profile> updated = new ArrayList<>(profiles);
        updated.remove(index);
        persist(updated, 0);
    }

    private boolean persist(List<Profile> updated, int selection) {
        try {
            store.save(updated);
        } catch (Exception failure) {
            message("Could not save Wi‑Fi profiles.");
            return false;
        }
        stopService(new Intent(this, MonitorService.class));
        profiles = updated;
        updateProfiles(selection);
        refreshStatus();
        return true;
    }

    private void updateProfiles(int selection) {
        List<String> names = new ArrayList<>();
        names.add("New profile");
        profiles.forEach(profile -> names.add(profile.label()));
        saved.setAdapter(adapter(names));
        saved.setSelection(selection);
        fill(selection);
    }

    private void fill(int selection) {
        Profile profile = selection > 0 ? profiles.get(selection - 1) : null;
        match.setSelection(profile == null ? 0 : profile.match().ordinal());
        pattern.setText(profile == null ? "" : profile.pattern());
        portal.setText(profile == null ? "" : profile.portal().toString());
        username.setText(profile == null ? "" : profile.username());
        password.setText(profile == null ? "" : profile.password());
        refreshStatus();
    }

    private void refreshStatus() {
        boolean on = MonitorService.running;
        status.setText(MonitorService.status);
        toggle.setText(on ? "Stop monitoring" : "Start monitoring");
        toggle.setEnabled(on || (storageAvailable && !profiles.isEmpty()));
        check.setVisibility(on ? View.VISIBLE : View.GONE);
        save.setEnabled(storageAvailable);
        delete.setVisibility(saved.getSelectedItemPosition() > 0 ? View.VISIBLE : View.GONE);
        delete.setEnabled(storageAvailable);
    }

    @Override public void onResume() {
        super.onResume();
        MonitorService.observer = refresh;
        refreshStatus();
    }

    @Override public void onPause() {
        if (MonitorService.observer == refresh) MonitorService.observer = null;
        super.onPause();
    }

    private EditText field(String title, String hint, int inputType) {
        TextView titleView = label(root, title, 14, SECONDARY, true);
        ((LinearLayout.LayoutParams) titleView.getLayoutParams()).topMargin = dp(11);
        EditText field = new EditText(this);
        field.setSingleLine();
        field.setInputType(inputType);
        field.setHint(hint);
        field.setContentDescription(title);
        field.setTextSize(16);
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        row(root, field, 0);
        return field;
    }

    private TextView label(LinearLayout container, String value, int size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        row(container, text, 4);
        return text;
    }

    private Button button(LinearLayout container, String value, Runnable click) {
        Button button = new Button(this);
        button.setText(value);
        button.setAllCaps(false);
        button.setOnClickListener(view -> click.run());
        row(container, button, 5);
        return button;
    }

    private ArrayAdapter<String> adapter(List<String> values) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    private void row(LinearLayout container, View view, int top) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(top);
        container.addView(view, layout);
    }

    private GradientDrawable background(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(18));
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void message(String value) {
        new AlertDialog.Builder(this).setMessage(value).setPositiveButton("OK", null).show();
    }
}
