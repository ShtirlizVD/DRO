package com.dro.lathe;

import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.util.Set;

public class SettingsActivity extends AppCompatActivity {

    private SharedPreferences prefs;

    // Пока спиннеры инициализируются программно (loadSettings), их слушатели
    // срабатывают при первом layout — это НЕ выбор пользователя, prefs не трогаем.
    private boolean spinnerInitialized = false;

    // Разрешения энкодера в мм; порядок СТРОГО совпадает со списком R.array.resolutions:
    // «1 мкм», «5 мкм», «10 мкм», «0.5 мкм» (0.0005 мм)
    private static final float[] RESOLUTIONS_MM = {0.001f, 0.005f, 0.01f, 0.0005f};

    private Spinner spinnerResolutionX, spinnerResolutionZ;
    private CheckBox cbInvertX, cbInvertZ;
    private Switch switchSound;
    private SeekBar seekProximity;
    private TextView tvProximity, tvDevice;
    private Button btnSelectDevice;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        // Включить полноэкранный режим
        enableFullscreenMode();

        prefs = getSharedPreferences("DRO_PREFS", MODE_PRIVATE);

        initViews();
        loadSettings();
    }

    private void initViews() {
        spinnerResolutionX = findViewById(R.id.spinner_resolution_x);
        spinnerResolutionZ = findViewById(R.id.spinner_resolution_z);
        cbInvertX = findViewById(R.id.cb_invert_x);
        cbInvertZ = findViewById(R.id.cb_invert_z);
        switchSound = findViewById(R.id.switch_sound);
        seekProximity = findViewById(R.id.seek_proximity);
        tvProximity = findViewById(R.id.tv_proximity);
        tvDevice = findViewById(R.id.tv_device);
        btnSelectDevice = findViewById(R.id.btn_select_device);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());

        // Select device button
        btnSelectDevice.setOnClickListener(v -> showDeviceDialog());

        // Resolution spinners with green text
        String[] resolutions = getResources().getStringArray(R.array.resolutions);
        ArrayAdapter<String> adapterX = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, resolutions) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                ((TextView) v).setTextColor(Color.parseColor("#FF00FF00")); // Green
                return v;
            }
            @Override
            public View getDropDownView(int position, View convertView, android.view.ViewGroup parent) {
                View v = super.getDropDownView(position, convertView, parent);
                ((TextView) v).setTextColor(Color.parseColor("#FFFFFFFF")); // White for dropdown
                return v;
            }
        };
        ArrayAdapter<String> adapterZ = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, resolutions) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                ((TextView) v).setTextColor(Color.parseColor("#FF00FF00")); // Green
                return v;
            }
            @Override
            public View getDropDownView(int position, View convertView, android.view.ViewGroup parent) {
                View v = super.getDropDownView(position, convertView, parent);
                ((TextView) v).setTextColor(Color.parseColor("#FFFFFFFF")); // White for dropdown
                return v;
            }
        };
        adapterX.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        adapterZ.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerResolutionX.setAdapter(adapterX);
        spinnerResolutionZ.setAdapter(adapterZ);

        spinnerResolutionX.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, android.view.View view, int position, long id) {
                if (!spinnerInitialized) return;
                prefs.edit().putFloat("resolution_x", RESOLUTIONS_MM[position]).apply();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });

        spinnerResolutionZ.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, android.view.View view, int position, long id) {
                if (!spinnerInitialized) return;
                prefs.edit().putFloat("resolution_z", RESOLUTIONS_MM[position]).apply();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });

        // Sound
        switchSound.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean("sound", isChecked).apply();
        });

        // Invert checkboxes
        cbInvertX.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean("invert_x", isChecked).apply();
        });

        cbInvertZ.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean("invert_z", isChecked).apply();
        });

        // Proximity
        seekProximity.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tvProximity.setText(progress + " мм");
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                prefs.edit().putFloat("proximity_distance", seekBar.getProgress()).apply();
            }
        });
    }

    private void showDeviceDialog() {
        BluetoothAdapter bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
        if (bluetoothAdapter == null) {
            Toast.makeText(this, "Bluetooth не поддерживается", Toast.LENGTH_SHORT).show();
            return;
        }

        if (!bluetoothAdapter.isEnabled()) {
            Toast.makeText(this, "Bluetooth выключен", Toast.LENGTH_SHORT).show();
            return;
        }

        Set<BluetoothDevice> devices = bluetoothAdapter.getBondedDevices();
        if (devices == null || devices.isEmpty()) {
            Toast.makeText(this, R.string.no_paired_devices, Toast.LENGTH_SHORT).show();
            return;
        }

        final BluetoothDevice[] deviceArray = devices.toArray(new BluetoothDevice[0]);
        String[] names = new String[deviceArray.length];
        for (int i = 0; i < deviceArray.length; i++) {
            names[i] = deviceArray[i].getName() + "\n" + deviceArray[i].getAddress();
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.select_device)
                .setItems(names, (dialog, which) -> {
                    BluetoothDevice device = deviceArray[which];
                    String deviceName = device.getName();
                    String deviceAddr = device.getAddress();

                    // Сохраняем устройство
                    prefs.edit()
                            .putString("last_device", deviceAddr)
                            .putString("last_device_name", deviceName)
                            .apply();

                    updateDeviceDisplay(deviceName, deviceAddr);
                    Toast.makeText(this, "Устройство сохранено", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void loadSettings() {
        // Resolution X
        float resX = prefs.getFloat("resolution_x", 0.005f);
        int idxX = getResolutionIndex(resX);
        spinnerResolutionX.setSelection(idxX);

        // Resolution Z
        float resZ = prefs.getFloat("resolution_z", 0.005f);
        int idxZ = getResolutionIndex(resZ);
        spinnerResolutionZ.setSelection(idxZ);

        // Sound
        switchSound.setChecked(prefs.getBoolean("sound", true));

        // Invert
        cbInvertX.setChecked(prefs.getBoolean("invert_x", false));
        cbInvertZ.setChecked(prefs.getBoolean("invert_z", false));

        // Proximity
        int proximity = (int) prefs.getFloat("proximity_distance", 5.0f);
        seekProximity.setProgress(proximity);
        tvProximity.setText(proximity + " мм");

        // Device info
        String deviceAddr = prefs.getString("last_device", "");
        String deviceName = prefs.getString("last_device_name", "");
        updateDeviceDisplay(deviceName, deviceAddr);

        // Слушатели спиннеров срабатывают один раз при первом layout после setSelection —
        // включаем сохранение только ПОСЛЕ этого (post() выполняется после первого layout).
        spinnerResolutionX.post(() -> spinnerResolutionZ.post(() -> spinnerInitialized = true));
    }

    private void updateDeviceDisplay(String name, String address) {
        if (!address.isEmpty()) {
            tvDevice.setText((name.isEmpty() ? "DRO" : name) + "\n" + address);
            tvDevice.setTextColor(0xFF00FF00);
        } else {
            tvDevice.setText("Не выбрано");
            tvDevice.setTextColor(0xFF808080);
        }
    }

    private int getResolutionIndex(float value) {
        // ВАЖНО: сравнение float с double-литералами — ловушка:
        // (float) 0.001, прочитанный из prefs как double, равен 0.0010000000474...,
        // т.е. ЧУТЬ БОЛЬШЕ литерала 0.001, поэтому старая проверка value <= 0.001
        // НЕ срабатывала для 1 мкм и метод возвращал индекс "5 мкм", а слушатель
        // спиннера затирал сохранённое значение.
        // Кроме того, список теперь НЕ отсортирован по величине (последний пункт
        // 0.5 мкм меньше остальных), поэтому диапазоны не годятся — ищем точное
        // совпадение с одной из сохраняемых констант; нестандартное/старое значение
        // (например, 0.5 из прежнего варианта "0.5 мм") показываем ближайшим из списка.
        for (int i = 0; i < RESOLUTIONS_MM.length; i++) {
            if (Math.abs(value - RESOLUTIONS_MM[i]) < 1e-6f) return i;
        }
        int best = 0;
        float bestDiff = Float.MAX_VALUE;
        for (int i = 0; i < RESOLUTIONS_MM.length; i++) {
            float d = Math.abs(value - RESOLUTIONS_MM[i]);
            if (d < bestDiff) { bestDiff = d; best = i; }
        }
        return best;
    }

    private void enableFullscreenMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            );
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enableFullscreenMode();
        }
    }
}
