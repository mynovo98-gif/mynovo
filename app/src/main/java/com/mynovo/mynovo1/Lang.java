package com.mynovo.mynovo1;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;

/**
 * ระบบภาษา 3 ภาษา: ไทย (th) / English (en) / Português do Brasil (pt)
 *
 * วิธีใช้: ครอบข้อความด้วย Lang.tr("ข้อความ") แล้วมันจะแปลให้ตามภาษาที่เลือก
 * ถ้าไม่เจอในตาราง จะคืนข้อความเดิมกลับไป (ไม่พัง)
 * ถ้าจะเพิ่มข้อความใหม่ ให้เพิ่มบรรทัดในบล็อก static ด้านล่าง
 *
 * ภาษาที่เลือกจะถูกเก็บถาวรใน SharedPreferences "MynovoCore" คีย์ "lang"
 */
public final class Lang {
    public static final String[] CODES = {"th", "en", "pt"};
    public static final String[] NAMES = {"ไทย", "English", "Português (BR)"};

    private static final String PREFS = "MynovoCore";
    private static final String KEY = "lang";

    private static volatile String code = "th";
    private static final HashMap<String, String[]> T = new HashMap<>();

    private Lang() {}

    public static void init(Context c) {
        try {
            SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            code = valid(p.getString(KEY, "th"));
        } catch (Exception ignored) {
            code = "th";
        }
    }

    public static void set(Context c, String newCode) {
        code = valid(newCode);
        try {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, code).apply();
        } catch (Exception ignored) {}
    }

    public static String code() {
        return code;
    }

    private static String valid(String s) {
        for (String c : CODES) if (c.equals(s)) return c;
        return "th";
    }

    /** แปลข้อความ: key คือข้อความต้นฉบับในโค้ด (อังกฤษหรือไทย) */
    public static String tr(String key) {
        if (key == null) return null;
        String[] v = T.get(key);
        if (v == null) return key;
        switch (code) {
            case "en": return v[0];
            case "pt": return v[2];
            default:   return v[1];
        }
    }

    // key เป็นภาษาอังกฤษ
    private static void e(String en, String th, String pt) {
        T.put(en, new String[]{en, th, pt});
    }

    // key เป็นภาษาไทย
    private static void t(String th, String en, String pt) {
        T.put(th, new String[]{en, th, pt});
    }

    static {
        // ---------- ข้อความแจ้งเตือน (Toast) ----------
        e("Cannot assign a duplicate button!", "ไม่สามารถตั้งปุ่มซ้ำได้!", "Não é possível atribuir um botão duplicado!");
        e("This key is used by the D-Pad (walk buttons)", "ปุ่มนี้ถูกใช้เป็นปุ่มเดินอยู่แล้ว", "Esta tecla já é usada pelo D-Pad (botões de andar)");
        e("This key is already used by an on-screen button", "ปุ่มนี้ถูกใช้กับปุ่มบนหน้าจออยู่แล้ว", "Esta tecla já é usada por um botão na tela");
        e("This key is already used by another button", "ปุ่มนี้ถูกใช้กับปุ่มอื่นอยู่แล้ว", "Esta tecla já é usada por outro botão");
        e("Hotkey set to ", "ตั้งปุ่มลัดเป็น ", "Atalho definido como ");
        e("Keyboard released to the system (re-enable in system settings)", "ปล่อยคีย์บอร์ดคืนให้ระบบแล้ว (เปิดใหม่ได้ในตั้งค่าระบบ)", "Teclado devolvido ao sistema (reative nas configurações do sistema)");
        e("Typing mode: tap the icon to go back", "โหมดพิมพ์: แตะไอคอนเพื่อกลับ", "Modo de digitação: toque no ícone para voltar");
        e("The fire button is locked to automatic left click", "ปุ่มยิงถูกล็อคเป็นคลิกซ้ายอัตโนมัติ", "O botão de tiro está fixo no clique esquerdo automático");
        e("This key is already the show/hide buttons hotkey", "ปุ่มนี้เป็นปุ่มลัดซ่อน/แสดงปุ่มอยู่แล้ว", "Esta tecla já é o atalho de mostrar/ocultar botões");
        e("Cannot assign! This key is used by the D-Pad (walk buttons)", "ตั้งไม่ได้! ปุ่มนี้ถูกใช้เป็นปุ่มเดินอยู่", "Não é possível! Esta tecla é usada pelo D-Pad (botões de andar)");
        e("This key cannot be assigned twice!", "ปุ่มนี้ตั้งซ้ำไม่ได้!", "Esta tecla não pode ser atribuída duas vezes!");
        e("This key can be assigned to at most ", "ปุ่มนี้ตั้งได้สูงสุด ", "Esta tecla pode ser atribuída a no máximo ");
        e(" buttons", " ปุ่ม", " botões");
        e("Saved to preset ", "บันทึกลงชุดที่ ", "Salvo no preset ");
        e("Loaded preset ", "โหลดชุดที่ ", "Preset carregado: ");
        e("Using preset ", "ใช้ชุดที่ ", "Usando o preset ");
        e("Imported into preset ", "นำเข้าลงชุดที่ ", "Importado para o preset ");
        e("Buttons reset!", "รีเซ็ตปุ่มแล้ว!", "Botões redefinidos!");
        e("No buttons to share in this preset yet", "ชุดนี้ยังไม่มีปุ่มให้แชร์", "Este preset ainda não tem botões para compartilhar");
        e("Code copied (you can send it to a friend)", "คัดลอกโค้ดแล้ว (ส่งให้เพื่อนได้เลย)", "Código copiado (você pode enviar a um amigo)");
        e("Paste the code in the field first (tap the field, then paste)", "วางโค้ดในช่องก่อน (แตะช่องแล้ววาง)", "Cole o código no campo primeiro (toque no campo e cole)");
        e("Invalid code/file", "โค้ด/ไฟล์ไม่ถูกต้อง", "Código/arquivo inválido");
        e("Import failed", "นำเข้าไม่สำเร็จ", "Falha ao importar");
        e("No buttons to export in this preset yet", "ชุดนี้ยังไม่มีปุ่มให้ส่งออก", "Este preset ainda não tem botões para exportar");
        e("Cannot open the file picker", "เปิดตัวเลือกไฟล์ไม่ได้", "Não foi possível abrir o seletor de arquivos");
        e("Walk key changed", "เปลี่ยนปุ่มเดินแล้ว", "Tecla de andar alterada");
        e("Walk keys reset to W A S D", "รีเซ็ตปุ่มเดินเป็น W A S D แล้ว", "Teclas de andar redefinidas para W A S D");

        // ---------- กล่องคำเตือน ----------
        e("Close", "ปิด", "Fechar");
        e("OK", "ตกลง", "OK");
        e("Welcome to Blue Mouse Pro!", "ยินดีต้อนรับสู่ Blue Mouse Pro!", "Bem-vindo ao Blue Mouse Pro!");
        e("For the app to work at full performance:\n\n1. Set battery usage to 'Unrestricted'\n2. Make sure Shizuku permission is granted",
                "เพื่อให้แอปทำงานได้เต็มประสิทธิภาพ:\n\n1. ตั้งการใช้แบตเตอรี่เป็น 'ไม่จำกัด'\n2. ตรวจสอบว่าให้สิทธิ์ Shizuku แล้ว",
                "Para o app funcionar com desempenho total:\n\n1. Defina o uso da bateria como 'Sem restrições'\n2. Confirme que a permissão do Shizuku foi concedida");
        e("Reset buttons of preset ", "รีเซ็ตปุ่มของชุดที่ ", "Redefinir botões do preset ");
        e("All buttons on the screen for this game in preset ", "ปุ่มทั้งหมดบนหน้าจอของเกมนี้ในชุดที่ ", "Todos os botões na tela deste jogo no preset ");
        e(" will be deleted (other presets are not touched)", " จะถูกลบ (ชุดอื่นไม่ถูกแตะต้อง)", " serão excluídos (outros presets não serão afetados)");
        e("Import buttons", "นำเข้าปุ่ม", "Importar botões");
        e("Found ", "พบ ", "Encontrados ");
        e(" buttons\nExisting buttons in preset ", " ปุ่ม\nปุ่มเดิมในชุดที่ ", " botões\nBotões existentes no preset ");
        e(" will be replaced (other presets are not touched)", " จะถูกแทนที่ (ชุดอื่นไม่ถูกแตะต้อง)", " serão substituídos (outros presets não serão afetados)");

        // ---------- ปุ่มลัดซ่อน/แสดงปุ่ม ----------
        e("Press a hotkey... (BACK = cancel)", "กดปุ่มลัด... (BACK = ยกเลิก)", "Pressione um atalho... (BACK = cancelar)");
        e("Hotkey: ", "ปุ่มลัด: ", "Atalho: ");
        e("not set (tap to choose)", "ยังไม่ตั้ง (แตะเพื่อเลือก)", "não definido (toque para escolher)");
        e("Clear", "ล้าง", "Limpar");

        // ---------- FPS / รีคอยล์ ----------
        e("Show FPS: ", "แสดง FPS: ", "Mostrar FPS: ");
        e("ON", "เปิด", "LIGADO");
        e("OFF", "ปิด", "DESLIGADO");
        e("Recoil: ON", "แรงถอย: เปิด", "Recuo: LIGADO");
        e("Recoil: OFF", "แรงถอย: ปิด", "Recuo: DESLIGADO");
        t("ลากลง", "Pull down", "Puxar para baixo");
        t("ลากขึ้น", "Pull up", "Puxar para cima");
        t("ความแรง: ", "Strength: ", "Força: ");

        // ---------- เมนูเพิ่มปุ่ม ----------
        e("Add control", "เพิ่มปุ่มควบคุม", "Adicionar controle");
        t("ปุ่มแตะ", "Tap button", "Botão de toque");
        t("ปุ่มเดิน", "Walk (D-Pad)", "Andar (D-Pad)");
        t("ล็อคเมาส์", "Mouse lock", "Travar mouse");
        e("Rapid tap", "แตะรัว", "Toque rápido");
        t("ปุ่มยิง", "Fire button", "Botão de tiro");

        // ---------- ตั้งค่าระบบ ----------
        e("System Settings", "ตั้งค่าระบบ", "Configurações do sistema");
        e("Language", "ภาษา", "Idioma");
        e("Menu icon opacity", "ความทึบไอคอนเมนู", "Opacidade do ícone do menu");
        e("Joystick button size (DPAD Size): ", "ขนาดปุ่มเดิน (DPAD Size): ", "Tamanho do D-Pad: ");
        e("All buttons size (Button Size): ", "ขนาดปุ่มทั้งหมด: ", "Tamanho de todos os botões: ");
        e("All buttons opacity (Button Opacity): ", "ความทึบปุ่มทั้งหมด: ", "Opacidade de todos os botões: ");
        e("Virtual mouse size (Pointer Size)", "ขนาดเมาส์เสมือน", "Tamanho do mouse virtual");
        e("Mouse speed (Sensitivity): ", "ความเร็วเมาส์ (Sensitivity): ", "Velocidade do mouse (sensibilidade): ");
        e("Hotkey to show/hide buttons", "ปุ่มลัดซ่อน/แสดงปุ่ม", "Atalho para mostrar/ocultar botões");
        e("Show FPS", "แสดง FPS", "Mostrar FPS");
        e("Choose FPS (lock screen refresh rate)", "เลือก FPS (ล็อคอัตรารีเฟรชหน้าจอ)", "Escolher FPS (travar taxa de atualização)");
        e("CLOSE", "ปิด", "FECHAR");

        // ---------- หน้าบันทึกปุ่ม ----------
        t("บันทึกปุ่ม", "Save buttons", "Salvar botões");
        e("Choose preset", "เลือกชุดปุ่ม", "Escolher preset");
        e("Preset ", "ชุดที่ ", "Preset ");
        e("Manage buttons", "จัดการปุ่ม", "Gerenciar botões");
        e("Save", "บันทึก", "Salvar");
        t("โหลดปุ่ม", "Load buttons", "Carregar botões");
        e("Share buttons by code / file", "แชร์ปุ่มด้วยโค้ด / ไฟล์", "Compartilhar botões por código / arquivo");
        t("คัดลอกโค้ดปุ่ม", "Copy code", "Copiar código");
        t("ใส่โค้ดปุ่ม", "Paste code", "Colar código");
        t("บันทึกไฟล์ปุ่ม", "Export file", "Exportar arquivo");
        t("ใส่ไฟล์ปุ่ม", "Import file", "Importar arquivo");
        e("Paste the code here (tap the field, then paste)", "วางโค้ดที่นี่ (แตะช่องแล้ววาง)", "Cole o código aqui (toque no campo e cole)");
        e("Reset buttons", "รีเซ็ตปุ่ม", "Redefinir botões");

        // ---------- ตั้งค่าปุ่ม ----------
        e("Button Settings", "ตั้งค่าปุ่ม", "Configurações do botão");
        e("Joystick", "ปุ่มเดิน", "Joystick");
        e("View", "มุมมอง", "Visão");
        e("Mouse lock", "ล็อคเมาส์", "Travar mouse");
        e("Swipe", "ปัด", "Deslizar");
        e("Zoom", "ซูม", "Zoom");
        e("Fire", "ยิง", "Tiro");
        e("Tap", "แตะ", "Toque");
        e("  |  Key: ", "  |  ปุ่ม: ", "  |  Tecla: ");
        e("not assigned", "ยังไม่ได้ตั้ง", "não atribuída");
        e("X axis speed: ", "ความเร็วแกน X: ", "Velocidade do eixo X: ");
        e("Y axis speed: ", "ความเร็วแกน Y: ", "Velocidade do eixo Y: ");
        e("Send rate (Hz): ", "ความถี่ส่ง (Hz): ", "Taxa de envio (Hz): ");
        e("Frame sync (0)", "ซิงค์เฟรม (0)", "Sincronia de quadro (0)");
        e("Flick mode", "โหมดสบัดเมาส์", "Modo flick");
        e("Constant", "คงที่", "Constante");
        e("Bit", "บิต", "Bit");
        e("Start accelerating above speed (px/ms)", "เริ่มเร่งเมื่อเร็วเกิน (px/ms)", "Acelerar acima da velocidade (px/ms)");
        e("Acceleration strength (0 = no extra)", "แรงเร่ง (0 = ไม่เร่งเพิ่ม)", "Força da aceleração (0 = sem extra)");
        e("Max acceleration (x)", "ตัวคูณเร่งสูงสุด (x)", "Aceleração máxima (x)");
        e("Straight line correction", "ปรับเส้นตรง (Straight line)", "Correção de linha reta");
        e("X axis - horizontal line", "แกน X (ลากแนวนอน)", "Eixo X (linha horizontal)");
        e("Y axis - vertical line", "แกน Y (ลากแนวตั้ง)", "Eixo Y (linha vertical)");
        e("Off", "ปิด", "Desligado");
        e("On", "เปิด", "Ligado");
        e("Max angle to correct (degrees)", "มุมเบี่ยงสูงสุดที่แก้ (องศา)", "Ângulo máximo de correção (graus)");
        e("Strength (0 = none, 1 = full)", "ความแรง (0 = ไม่แก้, 1 = เต็ม)", "Força (0 = nenhuma, 1 = total)");
        e("Rapid tap mode", "โหมดแตะรัว", "Modo de toque rápido");
        e("Hold to repeat", "กดค้างเพื่อรัว", "Segurar para repetir");
        e("Press start/stop", "กดเริ่ม/กดหยุด", "Pressionar iniciar/parar");
        e("Interval between taps (ms): ", "ระยะห่างระหว่างแตะ (ms): ", "Intervalo entre toques (ms): ");
        e("Click duration (ms): ", "ระยะเวลาคลิก (ms): ", "Duração do clique (ms): ");

        // ---------- ตั้งค่าปุ่มเดิน (D-Pad) ----------
        e("Walk keys (D-Pad)", "ปุ่มเดิน (D-Pad)", "Teclas de andar (D-Pad)");
        e("Up", "เดินขึ้น", "Cima");
        e("Left", "เดินซ้าย", "Esquerda");
        e("Down", "เดินลง", "Baixo");
        e("Right", "เดินขวา", "Direita");
        e("Reset to W A S D", "รีเซ็ตเป็น W A S D", "Redefinir para W A S D");
        e("Press a key... (BACK = cancel)", "กดปุ่ม... (BACK = ยกเลิก)", "Pressione uma tecla... (BACK = cancelar)");

        // ---------- แจ้งเตือนของแอป ----------
        e("Close app", "ปิดแอป", "Fechar app");
        e("Blue Mouse Pro is running", "Blue Mouse Pro กำลังทำงาน", "Blue Mouse Pro em execução");
        e("Keymapper is ready", "พร้อมใช้งานคีย์แมปเปอร์", "Keymapper pronto");
    }
}
