package com.ds4.light;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.input.InputManager;
import android.hardware.lights.Light;
import android.hardware.lights.LightState;
import android.hardware.lights.LightsManager;
import android.hardware.lights.LightsRequest;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class MainActivity extends Activity {
    static final int N = 4;
    static final int REQ_FUNDO = 11;
    static final List<LightsManager> mgrs = new ArrayList<>();
    static final List<Light> lights = new ArrayList<>();
    static final List<String> nomesReais = new ArrayList<>();
    static final LightsManager.LightsSession[] sessoes = new LightsManager.LightsSession[N];
    static boolean preto = false; // tema claro é o padrão

    final float[] hue = new float[N];
    final int[] brilho = new int[N];
    final int[] vel = new int[N];
    final boolean[] rgbAtivo = new boolean[N];
    final EditText[][] campos = new EditText[N][3];
    final SeekBar[] barrasMatiz = new SeekBar[N];
    final TextView[] titulos = new TextView[N];
    TextView status, faixaBt;
    LinearLayout topo;
    LinearLayout raiz;
    SharedPreferences sp;
    String fundoPath;
    boolean fundoOk = true;
    boolean rodando = false;
    int tick = 0;
    final Handler handler = new Handler(Looper.getMainLooper());

    final Runnable ciclo = new Runnable() {
        public void run() {
            boolean algum = false;
            tick++;
            for (int i = 0; i < N; i++) {
                if (!rgbAtivo[i]) continue;
                algum = true;
                hue[i] = (hue[i] + vel[i]) % 360f;
                enviar(i, corDe(i));
                if (tick % 10 == 0) {
                    if (barrasMatiz[i] != null) barrasMatiz[i].setProgress((int) hue[i]);
                    atualizarCampos(i);
                }
            }
            if (algum) {
                handler.postDelayed(this, 100);
            } else {
                rodando = false;
            }
        }
    };

    final BroadcastReceiver btRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            atualizarBt();
        }
    };

    final InputManager.InputDeviceListener devListener = new InputManager.InputDeviceListener() {
        @Override public void onInputDeviceAdded(int id) { dispositivosMudaram(); }
        @Override public void onInputDeviceRemoved(int id) { dispositivosMudaram(); }
        @Override public void onInputDeviceChanged(int id) { dispositivosMudaram(); }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("clfc", MODE_PRIVATE);
        preto = sp.getInt("tema", 0) == 1;
        String p = sp.getString("fundo", "");
        fundoPath = p.isEmpty() ? null : p;
        for (int i = 0; i < N; i++) {
            brilho[i] = 255;
            vel[i] = 5;
            hue[i] = 0f;
        }
        setTitle("");
        modoImersivo();
        achar();
        construir();
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        registerReceiver(btRx, new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), Context.RECEIVER_NOT_EXPORTED);
        getSystemService(InputManager.class).registerInputDeviceListener(devListener, null);
        if (fundoPath != null && !fundoOk && Environment.isExternalStorageManager()) construir();
        atualizarBt();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try { unregisterReceiver(btRx); } catch (Exception ignored) {}
        getSystemService(InputManager.class).unregisterInputDeviceListener(devListener);
    }

    // esconde barra de status e de navegação; elas voltam ao arrastar a borda
    void modoImersivo() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) modoImersivo();
    }

    // ------------------------------------------------------------ Bluetooth

    boolean btOn() {
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter a = bm == null ? null : bm.getAdapter();
        return a != null && a.isEnabled();
    }

    /** Bluetooth ligou ou desligou: solta tudo se desligou, e atualiza a tela. */
    void atualizarBt() {
        if (!btOn()) {
            handler.removeCallbacks(ciclo);
            rodando = false;
            boolean tinha = false;
            for (int i = 0; i < N; i++) {
                tinha |= rgbAtivo[i] || sessoes[i] != null;
                rgbAtivo[i] = false;
            }
            fecharTodas();
            stopService(new Intent(this, KeepAlive.class));
            if (tinha) { construir(); return; }
        } else {
            achar();
        }
        visualBt();
    }

    void dispositivosMudaram() {
        if (!btOn()) return;
        List<String> antes = new ArrayList<>(nomesReais);
        achar();
        if (!antes.equals(nomesReais)) fecharTodas();
    }

    void visualBt() {
        boolean on = btOn();
        if (faixaBt != null) faixaBt.setVisibility(on ? View.GONE : View.VISIBLE);
        if (raiz == null) return;
        for (int k = 0; k < raiz.getChildCount(); k++) {
            View c = raiz.getChildAt(k);
            if (c == faixaBt || c == topo) continue;
            habilitar(c, on);
            c.setAlpha(on ? 1f : 0.4f);
        }
        if (on) for (int i = 0; i < N; i++) setCamposAtivos(i, !rgbAtivo[i]);
    }

    void habilitar(View v, boolean e) {
        v.setEnabled(e);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int k = 0; k < g.getChildCount(); k++) habilitar(g.getChildAt(k), e);
        }
    }

    // ------------------------------------------------------------ interface

    void construir() {
        int fundo = preto ? Color.BLACK : Color.WHITE;
        int texto = preto ? Color.WHITE : Color.BLACK;
        int secundario = preto ? Color.rgb(160, 160, 165) : Color.rgb(100, 100, 105);
        int divisor = preto ? Color.rgb(50, 50, 55) : Color.rgb(215, 215, 220);

        FrameLayout base = new FrameLayout(this);
        base.setBackgroundColor(fundo);
        Bitmap bmp = carregarFundo();
        fundoOk = fundoPath == null || bmp != null;
        if (bmp != null) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(bmp);
            base.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            View ov = new View(this);
            ov.setBackgroundColor(preto ? 0xB3000000 : 0xB3FFFFFF);
            base.addView(ov, new FrameLayout.LayoutParams(-1, -1));
        }

        ScrollView sv = new ScrollView(this);
        raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setPadding(56, 56, 56, 56);
        sv.addView(raiz);
        base.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        setContentView(base);

        faixaBt = new TextView(this);
        faixaBt.setText("Bluetooth desligado. Toque aqui para ativar.");
        faixaBt.setTextColor(Color.WHITE);
        faixaBt.setTextSize(14);
        faixaBt.setBackgroundColor(0xFFB00020);
        faixaBt.setPadding(32, 32, 32, 32);
        faixaBt.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        raiz.addView(faixaBt, new LinearLayout.LayoutParams(-1, -2));

        status = new TextView(this);
        status.setTextSize(14);
        status.setTextColor(secundario);
        status.setPadding(0, 16, 0, 16);
        status.setText("Controles conectados: " + lights.size());
        topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);
        topo.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        Button btnMenu = new Button(this);
        btnMenu.setText("Configurações");
        btnMenu.setAllCaps(false);
        btnMenu.setOnClickListener(v -> abrirMenu());
        topo.addView(btnMenu);
        raiz.addView(topo);

        for (int i = 0; i < N; i++) {
            final int idx = i;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(0, 36, 0, 36);

            TextView t = new TextView(this);
            t.setTextSize(18);
            t.setTextColor(texto);
            t.setText(tituloDe(i));
            titulos[i] = t;
            card.addView(t);

            SeekBar sm = new SeekBar(this);
            sm.setMax(360);
            sm.setProgress((int) hue[i]);
            sm.setProgressDrawable(gradienteMatiz());
            sm.setPadding(0, 24, 0, 24);
            sm.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar s, int p, boolean u) {
                    if (u && !rgbAtivo[idx]) { hue[idx] = p; atualizarCampos(idx); }
                }
                public void onStartTrackingTouch(SeekBar s) {}
                public void onStopTrackingTouch(SeekBar s) {}
            });
            barrasMatiz[i] = sm;
            card.addView(sm);

            TextView lb = new TextView(this);
            lb.setText("Brilho");
            lb.setTextColor(secundario);
            lb.setTextSize(12);
            card.addView(lb);

            SeekBar sb = new SeekBar(this);
            sb.setMax(255);
            sb.setProgress(brilho[i]);
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar s, int p, boolean u) {
                    if (u) { brilho[idx] = p; atualizarCampos(idx); }
                }
                public void onStartTrackingTouch(SeekBar s) {}
                public void onStopTrackingTouch(SeekBar s) {}
            });
            card.addView(sb);

            TextView lv = new TextView(this);
            lv.setText("Velocidade RGB");
            lv.setTextColor(secundario);
            lv.setTextSize(12);
            card.addView(lv);

            SeekBar sv2 = new SeekBar(this);
            sv2.setMax(19);
            sv2.setProgress(vel[i] - 1);
            sv2.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar s, int p, boolean u) {
                    if (u) vel[idx] = p + 1;
                }
                public void onStartTrackingTouch(SeekBar s) {}
                public void onStopTrackingTouch(SeekBar s) {}
            });
            card.addView(sv2);

            LinearLayout linha = new LinearLayout(this);
            linha.setOrientation(LinearLayout.HORIZONTAL);
            linha.setGravity(Gravity.CENTER_VERTICAL);
            String[] rot = {"R", "G", "B"};
            for (int j = 0; j < 3; j++) {
                EditText e = new EditText(this);
                e.setHint(rot[j]);
                e.setTextColor(texto);
                e.setHintTextColor(secundario);
                e.setInputType(InputType.TYPE_CLASS_NUMBER);
                e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(3)});
                e.setGravity(Gravity.CENTER);
                e.setTextSize(14);
                linha.addView(e, new LinearLayout.LayoutParams(0, -2, 1));
                campos[i][j] = e;
            }

            Switch sw = new Switch(this);
            sw.setText("RGB");
            sw.setTextColor(texto);
            sw.setChecked(rgbAtivo[i]);
            sw.setPadding(24, 0, 0, 0);
            sw.setOnCheckedChangeListener((v, on) -> {
                rgbAtivo[idx] = on;
                setCamposAtivos(idx, !on);
                if (on) {
                    if (!rodando) { rodando = true; handler.post(ciclo); }
                    ligarServico();
                } else {
                    fecharSessao(idx);
                    atualizarCampos(idx);
                    boolean algumRgb = false;
                    for (boolean a : rgbAtivo) algumRgb |= a;
                    if (!algumRgb) stopService(new Intent(MainActivity.this, KeepAlive.class));
                }
            });
            linha.addView(sw);

            card.addView(linha);
            raiz.addView(card);

            if (i < N - 1) {
                View linhaDiv = new View(this);
                linhaDiv.setBackgroundColor(divisor);
                raiz.addView(linhaDiv, new LinearLayout.LayoutParams(-1, 2));
            }

            setCamposAtivos(i, !rgbAtivo[i]);
            atualizarCampos(i);
        }

        Button aplicar = new Button(this);
        aplicar.setText("Aplicar");
        aplicar.setAllCaps(false);
        aplicar.setOnClickListener(v -> aplicarTudo());
        raiz.addView(aplicar);

        Button soltar = new Button(this);
        soltar.setText("Soltar tudo");
        soltar.setAllCaps(false);
        soltar.setOnClickListener(v -> soltar());
        raiz.addView(soltar);

        visualBt();
    }

    String tituloDe(int i) {
        String nome = i < nomesReais.size() ? nomesReais.get(i) : "sem controle";
        return "Controle " + (i + 1) + "  ·  " + nome;
    }

    void setCamposAtivos(int i, boolean ativo) {
        for (EditText e : campos[i]) e.setEnabled(ativo);
    }

    GradientDrawable gradienteMatiz() {
        int[] cores = new int[7];
        for (int k = 0; k < 7; k++) cores[k] = Color.HSVToColor(new float[]{k * 60f, 1f, 1f});
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, cores);
        g.setCornerRadius(40);
        g.setSize(-1, 40);
        return g;
    }

    int corDe(int i) {
        return Color.HSVToColor(new float[]{hue[i], 1f, brilho[i] / 255f});
    }

    void atualizarCampos(int i) {
        int cor = corDe(i);
        campos[i][0].setText(String.valueOf(Color.red(cor)));
        campos[i][1].setText(String.valueOf(Color.green(cor)));
        campos[i][2].setText(String.valueOf(Color.blue(cor)));
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------ controles

    void achar() {
        mgrs.clear();
        lights.clear();
        nomesReais.clear();
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null || (d.getSources() & InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD) continue;
            LightsManager m = d.getLightsManager();
            if (m == null) continue;
            for (Light l : m.getLights()) {
                if (l.hasRgbControl()) {
                    mgrs.add(m);
                    lights.add(l);
                    nomesReais.add(d.getName());
                    break;
                }
            }
        }
        if (status != null) status.setText("Controles conectados: " + lights.size());
        for (int i = 0; i < N; i++) {
            if (titulos[i] != null) titulos[i].setText(tituloDe(i));
        }
    }

    int lerCampo(EditText e) {
        String t = e.getText().toString().trim();
        if (t.isEmpty()) return 0;
        return Math.min(255, Integer.parseInt(t));
    }

    void enviar(int i, int cor) {
        if (i >= lights.size()) return;
        try {
            if (sessoes[i] == null) sessoes[i] = mgrs.get(i).openSession();
            LightState st = new LightState.Builder().setColor(cor).build();
            sessoes[i].requestLights(new LightsRequest.Builder().addLight(lights.get(i), st).build());
        } catch (Exception ex) {
            status.setText("Erro: " + ex);
        }
    }

    static void fecharSessao(int i) {
        if (sessoes[i] != null) {
            try { sessoes[i].close(); } catch (Exception ignored) {}
            sessoes[i] = null;
        }
    }

    static void fecharTodas() {
        for (int i = 0; i < N; i++) fecharSessao(i);
    }

    void ligarServico() {
        startForegroundService(new Intent(this, KeepAlive.class));
    }

    void aplicarTudo() {
        if (!btOn()) { toast("Ative o Bluetooth"); return; }
        achar();
        int feitos = 0;
        for (int i = 0; i < N && i < lights.size(); i++) {
            if (rgbAtivo[i]) continue;
            if (campos[i][0].length() == 0 && campos[i][1].length() == 0 && campos[i][2].length() == 0) continue;
            int r = lerCampo(campos[i][0]);
            int g = lerCampo(campos[i][1]);
            int b = lerCampo(campos[i][2]);
            fecharSessao(i);
            enviar(i, Color.rgb(r, g, b));
            feitos++;
        }
        if (feitos > 0) ligarServico();
        status.setText("Cores aplicadas em " + feitos + " de " + lights.size() + " controle(s)");
    }

    void soltar() {
        for (int i = 0; i < N; i++) {
            rgbAtivo[i] = false;
            fecharSessao(i);
        }
        stopService(new Intent(this, KeepAlive.class));
        construir();
        achar();
        status.setText("Luz solta (volta ao padrão)");
    }
    void abrirMenu() {
        String[] itens = {preto ? "Tema branco" : "Tema preto", "Salvar configuração",
                "Selecionar pré-configuração", "Escolher plano de fundo", "Remover plano de fundo"};
        new AlertDialog.Builder(this).setItems(itens, (d, w) -> {
            switch (w) {
                case 0:
                    preto = !preto;
                    sp.edit().putInt("tema", preto ? 1 : 0).apply();
                    construir();
                    achar();
                    break;
                case 1: dialogoSalvar(); break;
                case 2: dialogoCarregar(); break;
                case 3: escolherFundo(); break;
                case 4:
                    fundoPath = null;
                    sp.edit().putString("fundo", "").apply();
                    construir();
                    break;
            }
        }).show();
    }
    // ------------------------------------------------------------ menu

    @Override
    public boolean onCreateOptionsMenu(Menu m) {
        m.add(0, 1, 0, "Tema");
        m.add(0, 2, 1, "Salvar configuração");
        m.add(0, 3, 2, "Selecionar pré-configuração");
        m.add(0, 4, 3, "Escolher plano de fundo");
        m.add(0, 5, 4, "Remover plano de fundo");
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu m) {
        m.findItem(1).setTitle(preto ? "Tema branco" : "Tema preto");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case 1:
                preto = !preto;
                sp.edit().putInt("tema", preto ? 1 : 0).apply();
                construir();
                achar();
                return true;
            case 2:
                dialogoSalvar();
                return true;
            case 3:
                dialogoCarregar();
                return true;
            case 4:
                escolherFundo();
                return true;
            case 5:
                fundoPath = null;
                    sp.edit().putString("fundo", "").apply();
                construir();
                return true;
            default:
                return super.onOptionsItemSelected(item);
        }
    }

    // ------------------------------------------------------------ armazenamento e presets

    boolean garantirArmazenamento() {
        if (Environment.isExternalStorageManager()) return true;
        toast("Permita \"Acesso a todos os arquivos\" para o CLFC e toque de novo");
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        }
        return false;
    }

    File pasta() {
        File d = new File(Environment.getExternalStorageDirectory(), "Documents/CLFC");
        d.mkdirs();
        return d;
    }

    void dialogoSalvar() {
        if (!garantirArmazenamento()) return;
        final EditText e = new EditText(this);
        e.setHint("Nome da configuração");
        e.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Salvar configuração")
                .setView(e)
                .setPositiveButton("Salvar", (d, w) -> salvarPreset(e.getText().toString()))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    void salvarPreset(String bruto) {
        String nome = bruto.trim().replaceAll("[^\\p{L}\\p{N}_ -]", "_");
        if (nome.isEmpty()) nome = "config";
        try {
            JSONObject o = new JSONObject();
            o.put("tema", preto ? 1 : 0);
            o.put("fundo", fundoPath == null ? "" : fundoPath);
            JSONArray a = new JSONArray();
            for (int i = 0; i < N; i++) {
                JSONObject c = new JSONObject();
                c.put("matiz", Math.round(hue[i]));
                c.put("brilho", brilho[i]);
                c.put("velocidade", vel[i]);
                c.put("rgb", rgbAtivo[i]);
                c.put("r", lerCampo(campos[i][0]));
                c.put("g", lerCampo(campos[i][1]));
                c.put("b", lerCampo(campos[i][2]));
                a.put(c);
            }
            o.put("controles", a);
            FileOutputStream os = new FileOutputStream(new File(pasta(), nome + ".json"));
            os.write(o.toString(2).getBytes("UTF-8"));
            os.close();
            toast("Salva em Documents/CLFC/" + nome + ".json");
        } catch (Exception ex) {
            toast("Erro ao salvar: " + ex.getMessage());
        }
    }

    void dialogoCarregar() {
        if (!garantirArmazenamento()) return;
        final File[] fs = pasta().listFiles((d, n) -> n.endsWith(".json"));
        if (fs == null || fs.length == 0) {
            toast("Nenhuma configuração salva em Documents/CLFC");
            return;
        }
        Arrays.sort(fs);
        String[] nomes = new String[fs.length];
        for (int i = 0; i < fs.length; i++) nomes[i] = fs[i].getName().replace(".json", "");
        new AlertDialog.Builder(this)
                .setTitle("Pré-configurações")
                .setItems(nomes, (d, w) -> carregarPreset(fs[w]))
                .show();
    }

    int lim(int v, int min, int max) {
        return Math.min(max, Math.max(min, v));
    }

    void carregarPreset(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            JSONObject o = new JSONObject(bo.toString("UTF-8"));
            preto = o.optInt("tema", 0) == 1;
            String p = o.optString("fundo", "");
            fundoPath = p.isEmpty() ? null : p;
            sp.edit().putInt("tema", preto ? 1 : 0).putString("fundo", fundoPath == null ? "" : fundoPath).apply();
            int[][] salvo = new int[N][3];
            for (int i = 0; i < N; i++) salvo[i] = new int[]{-1, -1, -1};
            JSONArray a = o.optJSONArray("controles");
            boolean bt = btOn();
            if (a != null) {
                for (int i = 0; i < N && i < a.length(); i++) {
                    JSONObject c = a.getJSONObject(i);
                    hue[i] = lim(c.optInt("matiz", 0), 0, 359);
                    brilho[i] = lim(c.optInt("brilho", 255), 0, 255);
                    vel[i] = lim(c.optInt("velocidade", 5), 1, 20);
                    rgbAtivo[i] = bt && c.optBoolean("rgb", false);
                    salvo[i][0] = lim(c.optInt("r", 0), 0, 255);
                    salvo[i][1] = lim(c.optInt("g", 0), 0, 255);
                    salvo[i][2] = lim(c.optInt("b", 0), 0, 255);
                }
            }
            construir();
            boolean algumRgb = false;
            for (int i = 0; i < N; i++) {
                if (!rgbAtivo[i] && salvo[i][0] >= 0) {
                    campos[i][0].setText(String.valueOf(salvo[i][0]));
                    campos[i][1].setText(String.valueOf(salvo[i][1]));
                    campos[i][2].setText(String.valueOf(salvo[i][2]));
                }
                algumRgb |= rgbAtivo[i];
            }
            if (algumRgb) {
                if (!rodando) { rodando = true; handler.post(ciclo); }
                ligarServico();
            }
            toast("Carregada: " + f.getName().replace(".json", "") + ". Toque em Aplicar.");
        } catch (Exception e) {
            toast("Erro ao carregar: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------ plano de fundo

    Bitmap carregarFundo() {
        if (fundoPath == null) return null;
        try {
            if (!new File(fundoPath).exists()) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(fundoPath, o);
            int w = getResources().getDisplayMetrics().widthPixels;
            o.inSampleSize = Math.max(1, Integer.highestOneBit(Math.max(1, o.outWidth / w)));
            o.inJustDecodeBounds = false;
            return BitmapFactory.decodeFile(fundoPath, o);
        } catch (Throwable t) {
            return null;
        }
    }

    void escolherFundo() {
        if (!garantirArmazenamento()) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        startActivityForResult(i, REQ_FUNDO);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_FUNDO || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        new Thread(() -> {
            try {
                final File out = new File(pasta(), "fundo_" + System.currentTimeMillis() + ".jpg");
                InputStream in = getContentResolver().openInputStream(uri);
                FileOutputStream os = new FileOutputStream(out);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                os.close();
                in.close();
                runOnUiThread(() -> {
                    fundoPath = out.getAbsolutePath();
                    sp.edit().putString("fundo", fundoPath).apply();
                    construir();
                    toast("Plano de fundo definido");
                });
            } catch (Exception e) {
                final String msg = String.valueOf(e.getMessage());
                runOnUiThread(() -> toast("Erro no plano de fundo: " + msg));
            }
        }).start();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(ciclo);
        super.onDestroy();
    }
}
