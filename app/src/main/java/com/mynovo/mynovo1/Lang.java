package com.mynovo.mynovo1;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;

/**
 * ระบบภาษา 4 ภาษา (+ Tiếng Việt: vi): ไทย (th) / English (en) / Português do Brasil (pt)
 *
 * วิธีใช้: ครอบข้อความด้วย Lang.tr("ข้อความ") แล้วมันจะแปลให้ตามภาษาที่เลือก
 * ถ้าไม่เจอในตาราง จะคืนข้อความเดิมกลับไป (ไม่พัง)
 * ถ้าจะเพิ่มข้อความใหม่ ให้เพิ่มบรรทัดในบล็อก static ด้านล่าง
 *
 * ภาษาที่เลือกจะถูกเก็บถาวรใน SharedPreferences "MynovoCore" คีย์ "lang"
 */
public final class Lang {
    public static final String[] CODES = {"th", "en", "pt", "vi"};
    public static final String[] NAMES = {"ไทย", "English", "Português (BR)", "Tiếng Việt"};

    private static final String PREFS = "MynovoCore";
    private static final String KEY = "lang";

    private static volatile String code = "th";
    private static final HashMap<String, String[]> T = new HashMap<>();

    private static final HashMap<String, String> VI = new HashMap<>();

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
        if ("vi".equals(code)) {
            String s = VI.get(key);
            if (s != null) return s;
        }
        String[] v = T.get(key);
        if (v == null) return key;
        switch (code) {
            case "en":
            case "vi": return v[0];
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

    private static void v(String key, String vi) {
        VI.put(key, vi);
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
        e("Joystick radius (%): ", "รัศมีจอยสติ๊ก (%): ", "Raio do joystick (%): ");

        // ---------- แจ้งเตือนของแอป ----------
        e("Close app", "ปิดแอป", "Fechar app");
        e("Blue Mouse Pro is running", "Blue Mouse Pro กำลังทำงาน", "Blue Mouse Pro em execução");
        e("Keymapper is ready", "พร้อมใช้งานคีย์แมปเปอร์", "Keymapper pronto");

        // =====================================================================
        // ========== หน้าหลักของแอป (MainActivity + แถบเมนูล่าง) ==========
        // =====================================================================

        // ---------- แถบเมนูล่าง ----------
        e("Start Game", "เริ่มเกม", "Iniciar jogo");
        e("Account", "บัญชี", "Conta");
        e("Activation", "แอคติเวท", "Ativação");
        e("Settings", "ตั้งค่า", "Configurações");

        // ---------- สถานะ Shizuku / Activation ----------
        e("Shizuku Connected Successfully!", "เชื่อมต่อ Shizuku สำเร็จ!", "Shizuku conectado com sucesso!");
        e("Shizuku Permission Denied", "ไม่ได้รับสิทธิ์ Shizuku", "Permissão do Shizuku negada");
        e("Status: Activated & Ready (Command Active)", "สถานะ: เปิดใช้งานแล้วและพร้อมใช้ (Command ทำงานอยู่)", "Status: Ativado e pronto (Command ativo)");
        e("Status: Activated & Ready (Shizuku Active)", "สถานะ: เปิดใช้งานแล้วและพร้อมใช้ (Shizuku ทำงานอยู่)", "Status: Ativado e pronto (Shizuku ativo)");
        e("Status: Not Activated (Tap to Activate)", "สถานะ: ยังไม่ได้เปิดใช้งาน (แตะเพื่อเปิดใช้งาน)", "Status: Não ativado (toque para ativar)");
        e("Status: Checking...", "สถานะ: กำลังตรวจสอบ...", "Status: Verificando...");

        // ---------- หน้าเริ่มเกม ----------
        e("Activation Center", "ศูนย์แอคติเวท", "Central de ativação");
        e("Available peripherals", "อุปกรณ์ต่อพ่วงที่ใช้ได้", "Periféricos disponíveis");
        e("My game", "เกมของฉัน", "Meus jogos");
        e("＋ Add Game (Max 5)", "＋ เพิ่มเกม (สูงสุด 5)", "＋ Adicionar jogo (máx. 5)");
        e("Maximum 5 games allowed", "เพิ่มได้สูงสุด 5 เกม", "Máximo de 5 jogos");
        e("• No peripherals connected", "• ไม่มีอุปกรณ์ต่อพ่วงที่เชื่อมต่อ", "• Nenhum periférico conectado");
        e("Game removed", "ลบเกมแล้ว", "Jogo removido");
        e("Please activate the Shizuku system before entering the game!", "กรุณาแอคติเวทระบบ Shizuku ก่อนเข้าเกม!", "Ative o sistema Shizuku antes de entrar no jogo!");
        e("No apps found", "ไม่พบแอป", "Nenhum app encontrado");
        e("🎮 Select Game or App (Max 5)", "🎮 เลือกเกมหรือแอป (สูงสุด 5)", "🎮 Selecione jogo ou app (máx. 5)");
        e("🔍 Search app...", "🔍 ค้นหาแอป...", "🔍 Buscar app...");
        e("Game already added", "เพิ่มเกมนี้ไปแล้ว", "Jogo já adicionado");
        e("Added: ", "เพิ่มแล้ว: ", "Adicionado: ");
        e("Error loading apps: ", "โหลดแอปไม่สำเร็จ: ", "Erro ao carregar apps: ");

        // ---------- หน้า Account ----------
        e("Account & Cloud Sync", "บัญชี & ซิงค์คลาวด์", "Conta e sincronização na nuvem");
        e("Email", "อีเมล", "E-mail");
        e("Password (min 6)", "รหัสผ่าน (อย่างน้อย 6 ตัว)", "Senha (mín. 6)");
        t("เข้าสู่ระบบ", "Log in", "Entrar");
        t("สร้างแอคเคาท์", "Create account", "Criar conta");
        t("กรอกอีเมลและรหัสผ่านก่อน", "Enter your email and password first", "Digite seu e-mail e senha primeiro");
        t("กรอกอีเมล และรหัสผ่านอย่างน้อย 6 ตัว", "Enter an email and a password of at least 6 characters", "Digite um e-mail e uma senha com pelo menos 6 caracteres");
        t("Login สำเร็จ", "Login successful", "Login realizado com sucesso");
        t("สมัครสำเร็จ", "Registration successful", "Cadastro realizado com sucesso");
        e("Login failed", "เข้าสู่ระบบไม่สำเร็จ", "Falha no login");
        e("Register failed", "สมัครไม่สำเร็จ", "Falha no cadastro");
        t("รีเซ็ตรหัส/เปลี่ยนรหัส", "Reset / change password", "Redefinir / alterar senha");
        t("กรอกอีเมลก่อน", "Enter your email first", "Digite seu e-mail primeiro");
        t("ส่งลิงก์รีเซ็ตรหัสผ่านแล้ว", "Password reset link sent", "Link de redefinição de senha enviado");
        t("ส่งไม่สำเร็จ", "Failed to send", "Falha ao enviar");
        e("Signed in", "เข้าสู่ระบบแล้ว", "Conectado");
        e("(no email)", "(ไม่มีอีเมล)", "(sem e-mail)");
        e("LOGOUT", "ออกจากระบบ", "SAIR");
        e("Logged out", "ออกจากระบบแล้ว", "Sessão encerrada");

        // ---------- Terminal ----------
        e("Terminal (Shizuku)", "เทอร์มินัล (Shizuku)", "Terminal (Shizuku)");
        e("Ready for commands... (start Shizuku Service + grant permission first)", "พร้อมรับคำสั่ง... (รัน Shizuku Service + ขอสิทธิ์ก่อนใช้งาน)", "Pronto para comandos... (inicie o Shizuku Service e conceda a permissão primeiro)");
        e("Type a shell command e.g. ls, pwd, dumpsys ...", "พิมพ์คำสั่ง shell เช่น ls, pwd, dumpsys ...", "Digite um comando shell, ex.: ls, pwd, dumpsys ...");
        e("Copied", "คัดลอกแล้ว", "Copiado");
        e("Unavailable. Start the Shizuku Service and grant permission first (see Activation)", "ใช้งานไม่ได้ กรุณาเปิด Shizuku Service และขอสิทธิ์ก่อน (ดูที่ Activation)", "Indisponível. Inicie o Shizuku Service e conceda a permissão primeiro (veja Ativação)");
        e("(no output)", "(ไม่มีผลลัพธ์)", "(sem saída)");
        e("[16:9] adjusting screen ratio...", "[16:9] ปรับสัดส่วนจอ...", "[16:9] ajustando proporção da tela...");
        e("Original screen size restored", "คืนขนาดจอเดิมแล้ว", "Tamanho original da tela restaurado");
        e("Cannot read the screen size", "อ่านขนาดจอไม่ได้", "Não foi possível ler o tamanho da tela");
        e("This screen is already 16:9 or wider (", "จอนี้เป็น 16:9 หรือกว้างกว่าอยู่แล้ว (", "Esta tela já é 16:9 ou mais larga (");
        e(") no adjustment needed", ") ไม่ต้องปรับ", ") não precisa ajustar");
        e("16:9 set (", "ตั้ง 16:9 แล้ว (", "16:9 definido (");
        e("If the screen looks odd, press RESET to restore the original", "ถ้าจอแปลก กดปุ่ม RESET เพื่อคืนค่าเดิม", "Se a tela ficar estranha, pressione RESET para restaurar o original");

        // ---------- เลือกวิธี Activation ----------
        e("Please select the activation method.", "กรุณาเลือกวิธีแอคติเวท", "Selecione o método de ativação.");
        e("Shizuku Activation", "แอคติเวทด้วย Shizuku", "Ativação via Shizuku");
        e("Wireless Activation (ADB)", "แอคติเวทไร้สาย (ADB)", "Ativação sem fio (ADB)");
        e("Wired / Computer Activation", "แอคติเวทผ่านสาย / คอมพิวเตอร์", "Ativação por cabo / computador");
        e("Quick Activation (Command)", "แอคติเวทด่วน (Command)", "Ativação rápida (Command)");

        // ---------- Shizuku dialog ----------
        e("1. Start Shizuku service", "1. เปิดบริการ Shizuku", "1. Iniciar o serviço Shizuku");
        e("2. Grant permission to use Shizuku", "2. ให้สิทธิ์ใช้งาน Shizuku", "2. Conceder permissão para usar o Shizuku");
        e("3. Tap to Activate", "3. แตะเพื่อแอคติเวท", "3. Toque para ativar");
        e("READY", "พร้อม", "PRONTO");
        e("ACTIVATE", "แอคติเวท", "ATIVAR");
        e("RUN / ALLOW", "รัน / อนุญาต", "EXECUTAR / PERMITIR");
        e("Open Start in the Shizuku app, then come back to this page", "ไปเปิด Start ในแอป Shizuku แล้วกดกลับมาหน้านี้", "Abra Start no app Shizuku e volte para esta página");
        e("Shizuku app not found on this device", "ไม่พบแอป Shizuku ในเครื่อง", "App Shizuku não encontrado neste dispositivo");
        e("Please open the Shizuku app yourself", "กรุณาเปิดแอป Shizuku ด้วยตัวเอง", "Abra o app Shizuku manualmente");
        e("Tap 'Allow' in the Shizuku window", "กรุณากด 'อนุญาต (Allow)' ในหน้าต่าง Shizuku", "Toque em 'Permitir' na janela do Shizuku");
        e("Start the Shizuku Service in step 1 first", "กรุณาเปิด Shizuku Service ในข้อ 1 ก่อน", "Inicie o Shizuku Service no passo 1 primeiro");
        e("Error requesting permission", "เกิดข้อผิดพลาดในการขอสิทธิ์", "Erro ao solicitar a permissão");
        e("Activation Successful!", "แอคติเวทสำเร็จ!", "Ativação concluída!");
        e("An error occurred", "เกิดข้อผิดพลาด", "Ocorreu um erro");

        // ---------- Wired / PC dialog ----------
        e("1. Connect device via USB\n2. Enable USB Debugging\n3. Run PC activation command\n\nStatus:",
                "1. เชื่อมต่ออุปกรณ์ผ่าน USB\n2. เปิด USB Debugging\n3. รันคำสั่งแอคติเวทบนคอมพิวเตอร์\n\nสถานะ:",
                "1. Conecte o dispositivo via USB\n2. Ative a Depuração USB\n3. Execute o comando de ativação no PC\n\nStatus:");
        e(" [ ✅ Connected ]", " [ ✅ เชื่อมต่อแล้ว ]", " [ ✅ Conectado ]");
        e(" [ ❌ Not Connected ]", " [ ❌ ยังไม่เชื่อมต่อ ]", " [ ❌ Não conectado ]");
        e("Connection Successful!", "เชื่อมต่อสำเร็จ!", "Conexão bem-sucedida!");
        e("Connection not found", "ไม่พบการเชื่อมต่อ", "Conexão não encontrada");

        // ---------- Deactivation ----------
        e("Activation Status", "สถานะแอคติเวท", "Status da ativação");
        e("Current Status: Activated & Ready (Command Active)", "สถานะปัจจุบัน: เปิดใช้งานแล้วและพร้อมใช้ (Command ทำงานอยู่)", "Status atual: Ativado e pronto (Command ativo)");
        e("Current Status: Activated & Ready (Shizuku Active)", "สถานะปัจจุบัน: เปิดใช้งานแล้วและพร้อมใช้ (Shizuku ทำงานอยู่)", "Status atual: Ativado e pronto (Shizuku ativo)");
        e("Refresh Status", "รีเฟรชสถานะ", "Atualizar status");
        e("Status Refreshed", "รีเฟรชสถานะแล้ว", "Status atualizado");
        e("Deactivate", "ปิดการแอคติเวท", "Desativar");
        e("Failed to stop the server, try running the activate command again", "ปิด server ไม่สำเร็จ ลองรันคำสั่ง activate ใหม่อีกครั้ง", "Falha ao parar o servidor, tente executar o comando de ativação novamente");
        e("A connection is still active", "ยังมีทางเชื่อมที่ทำงานอยู่", "Ainda há uma conexão ativa");
        e("Deactivated", "ปิดการแอคติเวทแล้ว", "Desativado");

        // ---------- เปิดเกม ----------
        e("Please enable the 'Display over other apps' permission before entering the game", "กรุณาเปิดสิทธิ์ 'ปรากฏด้านบนสุด' ก่อนเข้าเกม", "Ative a permissão 'Sobrepor a outros apps' antes de entrar no jogo");
        e("Please enable 'Usage access' permission for the Blue Mouse Pro app", "กรุณาเปิดสิทธิ์ 'การเข้าถึงข้อมูลการใช้งาน' ให้แอป Blue Mouse Pro ด้วยครับ", "Ative a permissão 'Acesso ao uso' para o app Blue Mouse Pro");
        e("Cannot launch this app", "เปิดแอปนี้ไม่ได้", "Não foi possível abrir este app");
        e("Welcome to Blue Mouse Pro", "ยินดีต้อนรับสู่ Blue Mouse Pro", "Bem-vindo ao Blue Mouse Pro");
        e("Error launching app", "เปิดแอปไม่สำเร็จ", "Erro ao abrir o app");

        // ---------- Screen recording / instant replay ----------
        e("Screen recording", "อัดหน้าจอ", "Gravação de tela");
        e("Start recording", "เริ่มอัดหน้าจอ", "Iniciar gravação");
        e("Stop recording", "หยุดอัด", "Parar gravação");
        e("Instant replay: ON", "รีเพลย์ย้อนหลัง: เปิด", "Replay instantâneo: LIGADO");
        e("Instant replay: OFF", "รีเพลย์ย้อนหลัง: ปิด", "Replay instantâneo: DESLIGADO");
        e("Save last clip", "เซฟคลิปล่าสุด", "Salvar último clipe");
        e("Replay length (seconds)", "ความยาวคลิปย้อนหลัง (วินาที)", "Duração do replay (segundos)");
        e("Recording hotkeys", "ปุ่มลัดอัดหน้าจอ", "Atalhos de gravação");
        e("Record key: ", "ปุ่มอัด: ", "Tecla de gravar: ");
        e("Save clip key: ", "ปุ่มเซฟคลิป: ", "Tecla de salvar clipe: ");
        e("Clear hotkeys", "ล้างปุ่มลัด", "Limpar atalhos");
        e("This key is used by a recording hotkey", "ปุ่มนี้ถูกใช้เป็นปุ่มลัดอัดหน้าจออยู่แล้ว", "Esta tecla já é usada por um atalho de gravação");
        e("Saved: Movies/BlueMouse/", "บันทึกแล้ว: Movies/BlueMouse/", "Salvo: Movies/BlueMouse/");
        e("Cannot open the screen capture dialog", "เปิดหน้าต่างขออนุญาตอัดหน้าจอไม่ได้", "Não foi possível abrir o diálogo de captura de tela");
        e("Screen capture was not allowed", "ไม่ได้อนุญาตให้อัดหน้าจอ", "A captura de tela não foi permitida");
        e("Cannot start screen capture: ", "เริ่มอัดหน้าจอไม่ได้: ", "Não foi possível iniciar a captura de tela: ");
        e("Turn Instant replay ON first", "เปิดรีเพลย์ย้อนหลังก่อน", "Ative o replay instantâneo primeiro");
        e("Saving the last clip...", "กำลังเซฟคลิปล่าสุด...", "Salvando o último clipe...");
        e("Flash Tap (last key wins)", "Flash Tap (ปุ่มที่กดทีหลังชนะ)", "Flash Tap (a última tecla vence)");

        // ---------- ข้อความที่เพิ่มแปลใหม่ ----------
        t("ลายเซ็นแอปไม่ถูกต้อง กรุณาติดตั้งจากไฟล์ของผู้พัฒนา", "Invalid app signature. Please install the developer's file.", "Assinatura do app inválida. Instale o arquivo do desenvolvedor.");
        v("ลายเซ็นแอปไม่ถูกต้อง กรุณาติดตั้งจากไฟล์ของผู้พัฒนา", "Chữ ký ứng dụng không hợp lệ. Hãy cài tệp của nhà phát triển.");
        t("ปิด", "Off", "Desligado");
        v("ปิด", "Tắt");
        t("(แอคติเวทสำเร็จเปิดใช้งานแอป)", "(Activated, app enabled)", "(Ativado, app liberado)");
        v("(แอคติเวทสำเร็จเปิดใช้งานแอป)", "(Đã kích hoạt, ứng dụng sẵn sàng)");
        t("คุณภาพภาพ", "Graphics", "Gráficos");
        v("คุณภาพภาพ", "Chất lượng ảnh");
        t("ข้อมูลเครื่อง", "Device info", "Informações do aparelho");
        v("ข้อมูลเครื่อง", "Thông tin máy");
        t("รุ่น: ", "Model: ", "Modelo: ");
        v("รุ่น: ", "Kiểu máy: ");
        t("\nหน้าจอ: ", "\nScreen: ", "\nTela: ");
        v("\nหน้าจอ: ", "\nMàn hình: ");
        t(" คอร์)", " cores)", " núcleos)");
        v(" คอร์)", " nhân)");
        t("กำลังตรวจสอบ...", "Checking...", "Verificando...");
        v("กำลังตรวจสอบ...", "Đang kiểm tra...");
        t("ไม่ทราบ", "Unknown", "Desconhecido");
        v("ไม่ทราบ", "Không rõ");
        t("VIP หมดอายุแล้ว", "VIP expired", "VIP expirado");
        v("VIP หมดอายุแล้ว", "VIP đã hết hạn");
        t("⏳ เหลืออีก %d วัน %02d:%02d:%02d", "⏳ %d days %02d:%02d:%02d left", "⏳ Restam %d dias %02d:%02d:%02d");
        v("⏳ เหลืออีก %d วัน %02d:%02d:%02d", "⏳ Còn %d ngày %02d:%02d:%02d");
        t("กรุณาเข้าสู่ระบบก่อนใช้งาน VIP", "Please log in to use VIP", "Entre na conta para usar o VIP");
        v("กรุณาเข้าสู่ระบบก่อนใช้งาน VIP", "Vui lòng đăng nhập để dùng VIP");
        t("ไปหน้าเข้าสู่ระบบ", "Go to login", "Ir para o login");
        v("ไปหน้าเข้าสู่ระบบ", "Đến trang đăng nhập");
        t("กำลังตรวจสอบสถานะ...", "Checking status...", "Verificando status...");
        v("กำลังตรวจสอบสถานะ...", "Đang kiểm tra trạng thái...");
        t("VIP ตลอดชีพ", "Lifetime VIP", "VIP vitalício");
        v("VIP ตลอดชีพ", "VIP trọn đời");
        t("VIP ใช้งานได้ถึง ", "VIP valid until ", "VIP válido até ");
        v("VIP ใช้งานได้ถึง ", "VIP có hiệu lực đến ");
        t("ยังไม่ได้เป็น VIP หรือหมดอายุแล้ว", "Not VIP or expired", "Sem VIP ou expirado");
        v("ยังไม่ได้เป็น VIP หรือหมดอายุแล้ว", "Chưa là VIP hoặc đã hết hạn");
        t("ตรวจสอบสถานะไม่สำเร็จ", "Status check failed", "Falha ao verificar o status");
        v("ตรวจสอบสถานะไม่สำเร็จ", "Kiểm tra trạng thái thất bại");
        t("กรอกโค้ด VIP", "Enter VIP code", "Digite o código VIP");
        v("กรอกโค้ด VIP", "Nhập mã VIP");
        t("เช่น VIP-ABC123", "e.g. VIP-ABC123", "ex.: VIP-ABC123");
        v("เช่น VIP-ABC123", "ví dụ VIP-ABC123");
        t("ใช้โค้ด", "Redeem", "Resgatar");
        v("ใช้โค้ด", "Dùng mã");
        t("กรอกโค้ดก่อน", "Enter a code first", "Digite um código primeiro");
        v("กรอกโค้ดก่อน", "Hãy nhập mã trước");
        t("รูปแบบโค้ดไม่ถูกต้อง", "Invalid code format", "Formato de código inválido");
        v("รูปแบบโค้ดไม่ถูกต้อง", "Định dạng mã không hợp lệ");
        t("อ่านโค้ดไม่สำเร็จ: ", "Could not read code: ", "Falha ao ler o código: ");
        v("อ่านโค้ดไม่สำเร็จ: ", "Không đọc được mã: ");
        t("ไม่พบโค้ดนี้", "Code not found", "Código não encontrado");
        v("ไม่พบโค้ดนี้", "Không tìm thấy mã");
        t("โค้ดนี้ถูกใช้ไปแล้ว", "This code has already been used", "Este código já foi usado");
        v("โค้ดนี้ถูกใช้ไปแล้ว", "Mã này đã được dùng");
        t("โค้ดไม่ถูกต้อง", "Invalid code", "Código inválido");
        v("โค้ดไม่ถูกต้อง", "Mã không hợp lệ");
        t("ใช้โค้ดสำเร็จ: VIP ตลอดชีพ", "Code redeemed: lifetime VIP", "Código resgatado: VIP vitalício");
        v("ใช้โค้ดสำเร็จ: VIP ตลอดชีพ", "Dùng mã thành công: VIP trọn đời");
        t("ใช้โค้ดสำเร็จ +", "Code redeemed +", "Código resgatado +");
        v("ใช้โค้ดสำเร็จ +", "Dùng mã thành công +");
        t(" วัน", " days", " dias");
        v(" วัน", " ngày");
        t("ใช้โค้ดไม่สำเร็จ", "Could not redeem code", "Falha ao resgatar o código");
        v("ใช้โค้ดไม่สำเร็จ", "Dùng mã không thành công");
        t("คืนเคอร์เซอร์เดิมแล้ว", "Default cursor restored", "Cursor original restaurado");
        v("คืนเคอร์เซอร์เดิมแล้ว", "Đã khôi phục con trỏ gốc");
        t("ยังไม่ได้อัปรูปเคอร์เซอร์", "No cursor image uploaded yet", "Nenhuma imagem de cursor enviada");
        v("ยังไม่ได้อัปรูปเคอร์เซอร์", "Chưa tải ảnh con trỏ lên");
        t("อัปโหลด GIF", "Upload GIF", "Enviar GIF");
        v("อัปโหลด GIF", "Tải GIF lên");
        t("อัปรูปเคอร์เซอร์สำเร็จ (กดปุ่มค้างเพื่อคืนค่าเดิม)", "Cursor uploaded (long-press to restore)", "Cursor enviado (segure para restaurar)");
        v("อัปรูปเคอร์เซอร์สำเร็จ (กดปุ่มค้างเพื่อคืนค่าเดิม)", "Đã tải con trỏ (giữ nút để khôi phục)");
        t("อัปรูปเคอร์เซอร์ไม่สำเร็จ", "Cursor upload failed", "Falha ao enviar o cursor");
        v("อัปรูปเคอร์เซอร์ไม่สำเร็จ", "Tải con trỏ thất bại");
        t("อัปโหลด GIF สำเร็จ", "GIF uploaded", "GIF enviado");
        v("อัปโหลด GIF สำเร็จ", "Đã tải GIF lên");
        t("อัปโหลดไม่สำเร็จ หรือไฟล์ใหญ่เกิน 20 MB", "Upload failed or file over 20 MB", "Falha no envio ou arquivo acima de 20 MB");
        v("อัปโหลดไม่สำเร็จ หรือไฟล์ใหญ่เกิน 20 MB", "Tải thất bại hoặc tệp lớn hơn 20 MB");
        t("16:9 เปิดอยู่", "16:9 is ON", "16:9 ligado");
        v("16:9 เปิดอยู่", "16:9 đang bật");
        t("16:9 ปิดอยู่", "16:9 is OFF", "16:9 desligado");
        v("16:9 ปิดอยู่", "16:9 đang tắt");
        t("อ่านขนาดจอไม่ได้ เช็ก Shizuku", "Cannot read screen size. Check Shizuku", "Não foi possível ler a tela. Verifique o Shizuku");
        v("อ่านขนาดจอไม่ได้ เช็ก Shizuku", "Không đọc được màn hình. Kiểm tra Shizuku");
        t("ตั้งค่าสัดส่วนจอ", "Screen ratio settings", "Configurar proporção da tela");
        v("ตั้งค่าสัดส่วนจอ", "Cài đặt tỷ lệ màn hình");
        t("กว้าง: ", "Width: ", "Largura: ");
        v("กว้าง: ", "Rộng: ");
        t("สูง: ", "Height: ", "Altura: ");
        v("สูง: ", "Cao: ");
        t("เลือกสัดส่วน", "Choose ratio", "Escolher proporção");
        v("เลือกสัดส่วน", "Chọn tỷ lệ");
        t("ใช้ขนาดนี้", "Use this size", "Usar este tamanho");
        v("ใช้ขนาดนี้", "Dùng kích thước này");
        t("เต็มจอ (ค่าเดิม)", "Full screen (original)", "Tela cheia (original)");
        v("เต็มจอ (ค่าเดิม)", "Toàn màn hình (gốc)");
        t("เปลี่ยนไม่ได้ เช็ก Shizuku", "Change failed. Check Shizuku", "Falha ao alterar. Verifique o Shizuku");
        v("เปลี่ยนไม่ได้ เช็ก Shizuku", "Không đổi được. Kiểm tra Shizuku");
        t("คลิกขวาตั้งได้สูงสุด 2 ปุ่ม", "Right click can be set to at most 2 buttons", "O clique direito aceita no máximo 2 botões");
        v("คลิกขวาตั้งได้สูงสุด 2 ปุ่ม", "Chuột phải gán tối đa 2 nút");
        t("InputServer: ต่อแล้ว", "InputServer: connected", "InputServer: conectado");
        v("InputServer: ต่อแล้ว", "InputServer: đã kết nối");
        t("InputServer: ยังไม่ต่อ", "InputServer: not connected", "InputServer: não conectado");
        v("InputServer: ยังไม่ต่อ", "InputServer: chưa kết nối");
        t("ยังไม่ได้เปิดสิทธิ์ แสดงทับแอปอื่น", "'Display over other apps' permission is off", "Permissão 'Sobrepor a outros apps' desativada");
        v("ยังไม่ได้เปิดสิทธิ์ แสดงทับแอปอื่น", "Chưa bật quyền hiển thị trên ứng dụng khác");
        e("This key is used to unlock the mouse", "ปุ่มนี้ใช้ปลดเมาส์อยู่", "Esta tecla é usada para liberar o mouse");
        v("This key is used to unlock the mouse", "Phím này đang dùng để mở khóa chuột");
        t("FPS จำลอง: ", "Simulated FPS: ", "FPS simulado: ");
        v("FPS จำลอง: ", "FPS giả lập: ");
        t("ฟีเจอร์นี้ใช้ได้เฉพาะ VIP", "This feature is VIP only", "Recurso exclusivo VIP");
        v("ฟีเจอร์นี้ใช้ได้เฉพาะ VIP", "Tính năng chỉ dành cho VIP");
        t("ว่าง = ใช้แถบความแรง", "Empty = use strength slider", "Vazio = usar a barra de força");
        v("ว่าง = ใช้แถบความแรง", "Trống = dùng thanh độ mạnh");
        t(" ค่า (", " values (", " valores (");
        v(" ค่า (", " giá trị (");
        t(" ms) หลังจากนั้นใช้ค่าสุดท้าย", " ms), then the last value repeats", " ms), depois usa o último valor");
        v(" ms) หลังจากนั้นใช้ค่าสุดท้าย", " ms), sau đó dùng giá trị cuối");
        t("ชุดแรงลาก (0-200) ค่าละ 50 ms คั่นด้วยเว้นวรรค", "Recoil pattern (0-200), 50 ms each, space separated", "Padrão de recuo (0-200), 50 ms cada, separado por espaço");
        v("ชุดแรงลาก (0-200) ค่าละ 50 ms คั่นด้วยเว้นวรรค", "Mẫu kéo (0-200), mỗi giá trị 50 ms, cách nhau bằng dấu cách");
        t("[debug] ขอสิทธิ์จับจอใหม่ (เกมจะโดนดันออกชั่วคราว)", "[debug] Requesting capture permission again (game is briefly covered)", "[debug] Pedindo permissão de captura (o jogo sai por um instante)");
        v("[debug] ขอสิทธิ์จับจอใหม่ (เกมจะโดนดันออกชั่วคราว)", "[debug] Xin lại quyền chụp màn hình (game bị che tạm thời)");
        e("Stopping recording...", "กำลังหยุดอัด...", "Parando gravação...");
        v("Stopping recording...", "Đang dừng ghi...");
        t("[debug] เริ่มอัดใช้ ", "[debug] Recording start took ", "[debug] Início da gravação levou ");
        v("[debug] เริ่มอัดใช้ ", "[debug] Bắt đầu ghi mất ");
        t("ขอสิทธิ์ใหม่", "new permission", "nova permissão");
        v("ขอสิทธิ์ใหม่", "xin quyền mới");
        t("ใช้สิทธิ์เดิม", "existing permission", "permissão existente");
        v("ใช้สิทธิ์เดิม", "dùng quyền cũ");
        t("เป้ากลางจอ", "Crosshair", "Mira");
        v("เป้ากลางจอ", "Tâm ngắm");
        t("พักหน้าจอ", "Screen rest", "Descanso de tela");
        v("พักหน้าจอ", "Màn hình nghỉ");
        t("เคอร์เซอร์เมาส์", "Mouse cursor", "Cursor do mouse");
        v("เคอร์เซอร์เมาส์", "Con trỏ chuột");
        t("ปุ่มแตะรัว: ", "Rapid tap key: ", "Tecla de toque rápido: ");
        v("ปุ่มแตะรัว: ", "Phím chạm nhanh: ");
        t("คีย์ปลดเมาส์ (กดค้าง): ", "Mouse release key (hold): ", "Tecla para liberar o mouse (segurar): ");
        v("คีย์ปลดเมาส์ (กดค้าง): ", "Phím mở khóa chuột (giữ): ");
        t("ตั้งค่าอัดคลิปปกติ", "Normal recording settings", "Configurar gravação normal");
        v("ตั้งค่าอัดคลิปปกติ", "Cài đặt ghi thường");
        e("Recording quality", "คุณภาพการอัด", "Qualidade da gravação");
        v("Recording quality", "Chất lượng ghi");
        t("เมนูเปิดไม่ได้: ", "Cannot open menu: ", "Não foi possível abrir o menu: ");
        v("เมนูเปิดไม่ได้: ", "Không mở được menu: ");
        t("คีย์บอร์ด: ", "Keyboard: ", "Teclado: ");
        v("คีย์บอร์ด: ", "Bàn phím: ");
        t("เมาส์: ", "Mouse: ", "Mouse: ");
        v("เมาส์: ", "Chuột: ");
        t("จอย: ", "Gamepad: ", "Controle: ");
        v("จอย: ", "Tay cầm: ");
        t("เสียง: ", "Audio: ", "Áudio: ");
        v("เสียง: ", "Âm thanh: ");
        t("ไม่มีอุปกรณ์ที่เชื่อมต่อ", "No devices connected", "Nenhum dispositivo conectado");
        v("ไม่มีอุปกรณ์ที่เชื่อมต่อ", "Không có thiết bị kết nối");
        t("อุณหภูมิแบต %.1f°C", "Battery temp %.1f°C", "Temp. da bateria %.1f°C");
        v("อุณหภูมิแบต %.1f°C", "Nhiệt độ pin %.1f°C");
        t("เลือก GIF สำหรับพรีเช็ต ", "Choose GIF for preset ", "Escolher GIF para o preset ");
        v("เลือก GIF สำหรับพรีเช็ต ", "Chọn GIF cho bộ ");
        t("ยังไม่มี GIF ที่อัปโหลด\nไปที่หน้าแรกของแอป กดปุ่มปากกา แล้วกด \"อัปโหลด GIF\"", "No GIFs uploaded yet\nOn the app home page tap the pen button, then 'Upload GIF'", "Nenhum GIF enviado\nNa tela inicial toque na caneta e em 'Enviar GIF'");
        v("ยังไม่มี GIF ที่อัปโหลด\nไปที่หน้าแรกของแอป กดปุ่มปากกา แล้วกด \"อัปโหลด GIF\"", "Chưa có GIF\nỞ trang chính, nhấn nút bút rồi chọn 'Tải GIF lên'");
        t("ตั้งค่าพักหน้าจอ", "Screen rest settings", "Configurar descanso de tela");
        v("ตั้งค่าพักหน้าจอ", "Cài đặt màn hình nghỉ");
        t("พรีเช็ต ", "Preset ", "Preset ");
        v("พรีเช็ต ", "Bộ ");
        t("พักอัตโนมัติเมื่อไม่ได้แตะ (นาที)", "Auto rest after no touch (minutes)", "Descansar sem toque (minutos)");
        v("พักอัตโนมัติเมื่อไม่ได้แตะ (นาที)", "Tự nghỉ khi không chạm (phút)");
        t("ความเข้มการหรี่จอ: ", "Screen dimming: ", "Escurecimento: ");
        v("ความเข้มการหรี่จอ: ", "Độ tối màn hình: ");
        t("เลือก GIF", "Choose GIF", "Escolher GIF");
        v("เลือก GIF", "Chọn GIF");
        t("ไม่ใช้ GIF", "No GIF", "Sem GIF");
        v("ไม่ใช้ GIF", "Không dùng GIF");
        t("ความจางของ GIF (ความทึบ): ", "GIF opacity: ", "Opacidade do GIF: ");
        v("ความจางของ GIF (ความทึบ): ", "Độ đậm của GIF: ");
        t("พักจอตอนนี้", "Rest now", "Descansar agora");
        v("พักจอตอนนี้", "Nghỉ ngay");
        t("GIF พักจอ: ", "Rest GIF: ", "GIF de descanso: ");
        v("GIF พักจอ: ", "GIF màn hình nghỉ: ");
        t("ไม่มี (จอดำ)", "None (black screen)", "Nenhum (tela preta)");
        v("ไม่มี (จอดำ)", "Không có (màn đen)");
        t("รีเซ็ตตำแหน่ง", "Reset position", "Redefinir posição");
        v("รีเซ็ตตำแหน่ง", "Đặt lại vị trí");
        t("ตำแหน่ง: ล็อคอยู่", "Position: locked", "Posição: travada");
        v("ตำแหน่ง: ล็อคอยู่", "Vị trí: đã khóa");
        t("ตำแหน่ง: ลากย้ายได้", "Position: draggable", "Posição: arrastável");
        v("ตำแหน่ง: ลากย้ายได้", "Vị trí: kéo được");
        t("แสดงคีย์บอร์ด/เมาส์: เปิด", "Keyboard/mouse display: ON", "Exibir teclado/mouse: ligado");
        v("แสดงคีย์บอร์ด/เมาส์: เปิด", "Hiện bàn phím/chuột: bật");
        t("แสดงคีย์บอร์ด/เมาส์: ปิด", "Keyboard/mouse display: OFF", "Exibir teclado/mouse: desligado");
        v("แสดงคีย์บอร์ด/เมาส์: ปิด", "Hiện bàn phím/chuột: tắt");
        t("ตั้งค่าเป้ากลางจอ", "Crosshair settings", "Configurar mira");
        v("ตั้งค่าเป้ากลางจอ", "Cài đặt tâm ngắm");
        t("เป้า: เปิด", "Crosshair: ON", "Mira: ligada");
        v("เป้า: เปิด", "Tâm ngắm: bật");
        t("เป้า: ปิด", "Crosshair: OFF", "Mira: desligada");
        v("เป้า: ปิด", "Tâm ngắm: tắt");
        t("เลือกเป้า", "Choose crosshair", "Escolher mira");
        v("เลือกเป้า", "Chọn tâm ngắm");
        t("ยังไม่มีรูป ใส่ crosshair_1.png ใน res/drawable", "No images. Add crosshair_1.png to res/drawable", "Sem imagens. Adicione crosshair_1.png em res/drawable");
        v("ยังไม่มีรูป ใส่ crosshair_1.png ใน res/drawable", "Chưa có ảnh. Thêm crosshair_1.png vào res/drawable");
        t("ขนาด: ", "Size: ", "Tamanho: ");
        v("ขนาด: ", "Kích thước: ");
        t("ความเข้ม: ", "Opacity: ", "Opacidade: ");
        v("ความเข้ม: ", "Độ đậm: ");
        t("เคอร์เซอร์ปกติ", "Normal cursor", "Cursor normal");
        v("เคอร์เซอร์ปกติ", "Con trỏ thường");
        t("ค่าเดิมของแอป", "App default", "Padrão do app");
        v("ค่าเดิมของแอป", "Mặc định của ứng dụng");
        t("เคอร์เซอร์เคลื่อนไหว", "Animated cursor", "Cursor animado");
        v("เคอร์เซอร์เคลื่อนไหว", "Con trỏ động");
        t("ดำ เด้งตอนคลิก", "Black, bounces on click", "Preto, pula ao clicar");
        v("ดำ เด้งตอนคลิก", "Đen, nảy khi nhấp");
        t("มีปุ่มยิงใช้คลิกซ้ายอยู่แล้ว ลบปุ่มยิงก่อน", "The fire button already uses left click. Delete it first", "O botão de tiro já usa o clique esquerdo. Exclua-o primeiro");
        v("มีปุ่มยิงใช้คลิกซ้ายอยู่แล้ว ลบปุ่มยิงก่อน", "Nút bắn đang dùng chuột trái. Hãy xóa nút bắn trước");
        e("Default", "ค่าเริ่มต้น", "Padrão");
        v("Default", "Mặc định");
        t("ความเร็วปุ่มเดิน: ", "Walk speed: ", "Velocidade de andar: ");
        v("ความเร็วปุ่มเดิน: ", "Tốc độ di chuyển: ");
        t("รีเซ็ตความเร็ว", "Reset speed", "Redefinir velocidade");
        v("รีเซ็ตความเร็ว", "Đặt lại tốc độ");
        t("รัศมีการลาก (%): ", "Drag radius (%): ", "Raio de arrasto (%): ");
        v("รัศมีการลาก (%): ", "Bán kính kéo (%): ");
        t("คีย์นี้ใช้เป็นปุ่มแตะรัวอยู่", "This key is used for rapid tap", "Esta tecla é usada no toque rápido");
        v("คีย์นี้ใช้เป็นปุ่มแตะรัวอยู่", "Phím này đang dùng cho chạm nhanh");
        t("แก้ไขค่าชดเชย (ระบบบิต)", "Edit compensation (bit mode)", "Editar compensação (modo bit)");
        v("แก้ไขค่าชดเชย (ระบบบิต)", "Sửa bù trừ (chế độ bit)");
        t("ความชัน", "Slope", "Inclinação");
        v("ความชัน", "Độ dốc");
        t("จุดตัด", "Intercept", "Interceptação");
        v("จุดตัด", "Điểm cắt");
        t("เปิดอยู่ (แตะเพื่อปิด)", "On (tap to turn off)", "Ligado (toque para desligar)");
        v("เปิดอยู่ (แตะเพื่อปิด)", "Đang bật (chạm để tắt)");
        t("ปิดอยู่ (แตะเพื่อเปิด)", "Off (tap to turn on)", "Desligado (toque para ligar)");
        v("ปิดอยู่ (แตะเพื่อเปิด)", "Đang tắt (chạm để bật)");
        t("ลิงก์ของฉัน (URL)", "My link (URL)", "Meu link (URL)");
        v("ลิงก์ของฉัน (URL)", "Liên kết của tôi (URL)");
        t("วาง URL ที่ ", "Paste URL no. ", "Cole a URL nº ");
        v("วาง URL ที่ ", "Dán URL số ");
        t("เปิด", "Open", "Abrir");
        v("เปิด", "Mở");
        t("ลอย", "Float", "Flutuar");
        v("ลอย", "Nổi");
        t("เว็บลอย: ล็อคอยู่", "Floating web: locked", "Web flutuante: travada");
        v("เว็บลอย: ล็อคอยู่", "Web nổi: đã khóa");
        t("เว็บลอย: ปรับได้", "Floating web: adjustable", "Web flutuante: ajustável");
        v("เว็บลอย: ปรับได้", "Web nổi: chỉnh được");
        t("ปิดเว็บลอย", "Close floating web", "Fechar web flutuante");
        v("ปิดเว็บลอย", "Đóng web nổi");
        t("ความทึบเว็บลอย: ", "Floating web opacity: ", "Opacidade da web flutuante: ");
        v("ความทึบเว็บลอย: ", "Độ đậm web nổi: ");
        t("ยังไม่ได้ใส่ URL", "No URL entered", "Nenhuma URL informada");
        v("ยังไม่ได้ใส่ URL", "Chưa nhập URL");
        t("หน้าต่างลอยเปิดได้เฉพาะลิงก์เว็บ", "Only web links can open in a floating window", "A janela flutuante só abre links da web");
        v("หน้าต่างลอยเปิดได้เฉพาะลิงก์เว็บ", "Cửa sổ nổi chỉ mở được liên kết web");
        t("≡ ลากตรงนี้", "≡ Drag here", "≡ Arraste aqui");
        v("≡ ลากตรงนี้", "≡ Kéo ở đây");
        t("ล็อค", "Lock", "Travar");
        v("ล็อค", "Khóa");
        t("สร้างหน้าต่างเว็บไม่ได้", "Cannot create web window", "Não foi possível criar a janela web");
        v("สร้างหน้าต่างเว็บไม่ได้", "Không tạo được cửa sổ web");
        t("บันทึก", "Save", "Salvar");
        v("บันทึก", "Lưu");
        t("ข้อความบนจอ", "On-screen text", "Texto na tela");
        v("ข้อความบนจอ", "Chữ trên màn hình");
        t("พิมพ์ข้อความ", "Type text", "Digite o texto");
        v("พิมพ์ข้อความ", "Nhập chữ");
        t("แสดง", "Show", "Mostrar");
        v("แสดง", "Hiện");
        t("ซ่อน", "Hide", "Ocultar");
        v("ซ่อน", "Ẩn");
        t("เล็กลง", "Smaller", "Menor");
        v("เล็กลง", "Nhỏ hơn");
        t("ใหญ่ขึ้น", "Bigger", "Maior");
        v("ใหญ่ขึ้น", "Lớn hơn");
        t("ลากย้าย", "Move", "Mover");
        v("ลากย้าย", "Di chuyển");
        t("ความทึบข้อความ", "Text opacity", "Opacidade do texto");
        v("ความทึบข้อความ", "Độ đậm chữ");
        t("รูปบนจอ", "On-screen image", "Imagem na tela");
        v("รูปบนจอ", "Ảnh trên màn hình");
        t("เลือกรูป", "Choose image", "Escolher imagem");
        v("เลือกรูป", "Chọn ảnh");
        t("ยังไม่มี GIF", "No GIF yet", "Nenhum GIF ainda");
        v("ยังไม่มี GIF", "Chưa có GIF");
        t("รูปที่ ", "Image ", "Imagem ");
        v("รูปที่ ", "Ảnh số ");
        t("รูปในเครื่อง", "Device image", "Imagem do aparelho");
        v("รูปในเครื่อง", "Ảnh trong máy");
        t("ปิดรูป", "Close image", "Fechar imagem");
        v("ปิดรูป", "Đóng ảnh");
        t("ความทึบรูป", "Image opacity", "Opacidade da imagem");
        v("ความทึบรูป", "Độ đậm ảnh");
        t("เปิดลิงก์ไม่ได้", "Cannot open link", "Não foi possível abrir o link");
        v("เปิดลิงก์ไม่ได้", "Không mở được liên kết");
        e("Unlimited", "ไม่จำกัด", "Ilimitado");
        v("Unlimited", "Không giới hạn");
        t("ตั้งค่าหน้าจอ", "Screen settings", "Configurar tela");
        v("ตั้งค่าหน้าจอ", "Cài đặt màn hình");
        t("ตั้งค่า", "Settings", "Configurações");
        v("ตั้งค่า", "Cài đặt");
        t("ตำแหน่งตัวชี้", "Pointer location", "Posição do ponteiro");
        v("ตำแหน่งตัวชี้", "Vị trí con trỏ");
        t("แสดงการแตะ", "Show taps", "Mostrar toques");
        v("แสดงการแตะ", "Hiện thao tác chạm");
        t("อัดคลิปปกติ", "Normal recording", "Gravação normal");
        v("อัดคลิปปกติ", "Ghi thường");
        t("เมนูเปิดไม่ได้บนเครื่องนี้ ลองปิดแล้วเปิดแอปใหม่", "Menu cannot open on this device. Close and reopen the app", "O menu não abre neste aparelho. Feche e reabra o app");
        v("เมนูเปิดไม่ได้บนเครื่องนี้ ลองปิดแล้วเปิดแอปใหม่", "Không mở được menu trên máy này. Hãy đóng rồi mở lại ứng dụng");
        t("เพิ่มปุ่มไม่ได้ (ตอนนี้มี ", "Cannot add button (there are ", "Não foi possível adicionar (há ");
        v("เพิ่มปุ่มไม่ได้ (ตอนนี้มี ", "Không thêm được nút (hiện có ");
        t(" ปุ่ม): ", " buttons): ", " botões): ");
        v(" ปุ่ม): ", " nút): ");
        t("ปลดเมาส์ชั่วคราว", "Temporarily release mouse", "Liberar mouse temporariamente");
        v("ปลดเมาส์ชั่วคราว", "Tạm mở khóa chuột");
        t("ล้างคีย์ปลดเมาส์", "Clear release key", "Limpar tecla de liberar");
        v("ล้างคีย์ปลดเมาส์", "Xóa phím mở khóa");
        t("ตั้งเป็นคลิกซ้าย (MS_L)", "Set as left click (MS_L)", "Definir como clique esquerdo (MS_L)");
        v("ตั้งเป็นคลิกซ้าย (MS_L)", "Đặt làm chuột trái (MS_L)");
        t("แตะรัว (กดปุ่มค้าง)", "Rapid tap (hold)", "Toque rápido (segurar)");
        v("แตะรัว (กดปุ่มค้าง)", "Chạm nhanh (giữ nút)");
        t("ใช้คลิกซ้าย", "Use left click", "Usar clique esquerdo");
        v("ใช้คลิกซ้าย", "Dùng chuột trái");
        t("ใช้คลิกขวา", "Use right click", "Usar clique direito");
        v("ใช้คลิกขวา", "Dùng chuột phải");
        t("VIP: ปลดล็อคฟีเจอร์แล้ว", "VIP: features unlocked", "VIP: recursos liberados");
        v("VIP: ปลดล็อคฟีเจอร์แล้ว", "VIP: đã mở khóa tính năng");
        e("Button delay: ", "ดีเลย์ปุ่ม: ", "Atraso do botão: ");
        v("Button delay: ", "Độ trễ nút: ");

        // ---------- Tiếng Việt ----------
        v("Cannot assign a duplicate button!", "Không thể gán trùng nút!");
        v("This key is used by the D-Pad (walk buttons)", "Phím này đang dùng cho D-Pad (nút di chuyển)");
        v("This key is already used by an on-screen button", "Phím này đã được dùng cho một nút trên màn hình");
        v("This key is already used by another button", "Phím này đã được dùng cho nút khác");
        v("Hotkey set to ", "Đã đặt phím tắt là ");
        v("Keyboard released to the system (re-enable in system settings)", "Đã trả bàn phím cho hệ thống (bật lại trong cài đặt hệ thống)");
        v("Typing mode: tap the icon to go back", "Chế độ gõ: chạm biểu tượng để quay lại");
        v("The fire button is locked to automatic left click", "Nút bắn được khóa vào chuột trái tự động");
        v("This key is already the show/hide buttons hotkey", "Phím này đã là phím tắt ẩn/hiện nút");
        v("Cannot assign! This key is used by the D-Pad (walk buttons)", "Không thể gán! Phím này đang dùng cho D-Pad (nút di chuyển)");
        v("This key cannot be assigned twice!", "Phím này không thể gán hai lần!");
        v("This key can be assigned to at most ", "Phím này chỉ gán được tối đa ");
        v(" buttons", " nút");
        v("Saved to preset ", "Đã lưu vào bộ ");
        v("Loaded preset ", "Đã tải bộ ");
        v("Using preset ", "Đang dùng bộ ");
        v("Imported into preset ", "Đã nhập vào bộ ");
        v("Buttons reset!", "Đã đặt lại nút!");
        v("No buttons to share in this preset yet", "Bộ này chưa có nút để chia sẻ");
        v("Code copied (you can send it to a friend)", "Đã sao chép mã (bạn có thể gửi cho bạn bè)");
        v("Paste the code in the field first (tap the field, then paste)", "Hãy dán mã vào ô trước (chạm vào ô rồi dán)");
        v("Invalid code/file", "Mã/tệp không hợp lệ");
        v("Import failed", "Nhập không thành công");
        v("No buttons to export in this preset yet", "Bộ này chưa có nút để xuất");
        v("Cannot open the file picker", "Không mở được trình chọn tệp");
        v("Walk key changed", "Đã đổi phím di chuyển");
        v("Walk keys reset to W A S D", "Đã đặt lại phím di chuyển về W A S D");
        v("Close", "Đóng");
        v("OK", "OK");
        v("Welcome to Blue Mouse Pro!", "Chào mừng đến với Blue Mouse Pro!");
        v("For the app to work at full performance:\n\n1. Set battery usage to 'Unrestricted'\n2. Make sure Shizuku permission is granted", "Để ứng dụng đạt hiệu năng tối đa:\n\n1. Đặt mức dùng pin thành 'Không hạn chế'\n2. Đảm bảo đã cấp quyền Shizuku");
        v("Reset buttons of preset ", "Đặt lại nút của bộ ");
        v("All buttons on the screen for this game in preset ", "Tất cả nút trên màn hình của trò chơi này trong bộ ");
        v(" will be deleted (other presets are not touched)", " sẽ bị xóa (các bộ khác không bị ảnh hưởng)");
        v("Import buttons", "Nhập nút");
        v("Found ", "Tìm thấy ");
        v(" buttons\nExisting buttons in preset ", " nút\nCác nút hiện có trong bộ ");
        v(" will be replaced (other presets are not touched)", " sẽ bị thay thế (các bộ khác không bị ảnh hưởng)");
        v("Press a hotkey... (BACK = cancel)", "Nhấn phím tắt... (BACK = hủy)");
        v("Hotkey: ", "Phím tắt: ");
        v("not set (tap to choose)", "chưa đặt (chạm để chọn)");
        v("Clear", "Xóa");
        v("Show FPS: ", "Hiện FPS: ");
        v("ON", "BẬT");
        v("OFF", "TẮT");
        v("Recoil: ON", "Giảm giật: BẬT");
        v("Recoil: OFF", "Giảm giật: TẮT");
        v("ลากลง", "Kéo xuống");
        v("ลากขึ้น", "Kéo lên");
        v("ความแรง: ", "Độ mạnh: ");
        v("Add control", "Thêm nút điều khiển");
        v("ปุ่มแตะ", "Nút chạm");
        v("ปุ่มเดิน", "Di chuyển (D-Pad)");
        v("ล็อคเมาส์", "Khóa chuột");
        v("Rapid tap", "Chạm nhanh");
        v("ปุ่มยิง", "Nút bắn");
        v("System Settings", "Cài đặt hệ thống");
        v("Language", "Ngôn ngữ");
        v("Menu icon opacity", "Độ mờ biểu tượng menu");
        v("Joystick button size (DPAD Size): ", "Kích thước D-Pad: ");
        v("All buttons size (Button Size): ", "Kích thước tất cả nút: ");
        v("All buttons opacity (Button Opacity): ", "Độ đậm tất cả nút: ");
        v("Virtual mouse size (Pointer Size)", "Kích thước chuột ảo");
        v("Mouse speed (Sensitivity): ", "Tốc độ chuột (độ nhạy): ");
        v("Hotkey to show/hide buttons", "Phím tắt ẩn/hiện nút");
        v("Show FPS", "Hiện FPS");
        v("Choose FPS (lock screen refresh rate)", "Chọn FPS (khóa tần số quét màn hình)");
        v("CLOSE", "ĐÓNG");
        v("บันทึกปุ่ม", "Lưu nút");
        v("Choose preset", "Chọn bộ nút");
        v("Preset ", "Bộ ");
        v("Manage buttons", "Quản lý nút");
        v("Save", "Lưu");
        v("โหลดปุ่ม", "Tải nút");
        v("Share buttons by code / file", "Chia sẻ nút bằng mã / tệp");
        v("คัดลอกโค้ดปุ่ม", "Sao chép mã");
        v("ใส่โค้ดปุ่ม", "Dán mã");
        v("บันทึกไฟล์ปุ่ม", "Xuất tệp");
        v("ใส่ไฟล์ปุ่ม", "Nhập tệp");
        v("Paste the code here (tap the field, then paste)", "Dán mã vào đây (chạm vào ô rồi dán)");
        v("Reset buttons", "Đặt lại nút");
        v("Button Settings", "Cài đặt nút");
        v("Joystick", "Cần điều khiển");
        v("View", "Góc nhìn");
        v("Mouse lock", "Khóa chuột");
        v("Swipe", "Vuốt");
        v("Zoom", "Thu phóng");
        v("Fire", "Bắn");
        v("Tap", "Chạm");
        v("  |  Key: ", "  |  Phím: ");
        v("not assigned", "chưa gán");
        v("X axis speed: ", "Tốc độ trục X: ");
        v("Y axis speed: ", "Tốc độ trục Y: ");
        v("Send rate (Hz): ", "Tần số gửi (Hz): ");
        v("Frame sync (0)", "Đồng bộ khung hình (0)");
        v("Flick mode", "Chế độ vẩy chuột");
        v("Constant", "Không đổi");
        v("Bit", "Bit");
        v("Start accelerating above speed (px/ms)", "Bắt đầu tăng tốc khi vượt tốc độ (px/ms)");
        v("Acceleration strength (0 = no extra)", "Lực tăng tốc (0 = không tăng thêm)");
        v("Max acceleration (x)", "Hệ số tăng tốc tối đa (x)");
        v("Straight line correction", "Hiệu chỉnh đường thẳng");
        v("X axis - horizontal line", "Trục X - đường ngang");
        v("Y axis - vertical line", "Trục Y - đường dọc");
        v("Off", "Tắt");
        v("On", "Bật");
        v("Max angle to correct (degrees)", "Góc lệch tối đa để chỉnh (độ)");
        v("Strength (0 = none, 1 = full)", "Độ mạnh (0 = không, 1 = tối đa)");
        v("Rapid tap mode", "Chế độ chạm nhanh");
        v("Hold to repeat", "Giữ để lặp lại");
        v("Press start/stop", "Nhấn để bắt đầu/dừng");
        v("Interval between taps (ms): ", "Khoảng cách giữa các lần chạm (ms): ");
        v("Click duration (ms): ", "Thời gian nhấp (ms): ");
        v("Walk keys (D-Pad)", "Phím di chuyển (D-Pad)");
        v("Up", "Lên");
        v("Left", "Trái");
        v("Down", "Xuống");
        v("Right", "Phải");
        v("Reset to W A S D", "Đặt lại về W A S D");
        v("Press a key... (BACK = cancel)", "Nhấn một phím... (BACK = hủy)");
        v("Joystick radius (%): ", "Bán kính cần điều khiển (%): ");
        v("Close app", "Đóng ứng dụng");
        v("Blue Mouse Pro is running", "Blue Mouse Pro đang chạy");
        v("Keymapper is ready", "Keymapper đã sẵn sàng");
        v("Start Game", "Vào game");
        v("Account", "Tài khoản");
        v("Activation", "Kích hoạt");
        v("Settings", "Cài đặt");
        v("Shizuku Connected Successfully!", "Đã kết nối Shizuku thành công!");
        v("Shizuku Permission Denied", "Quyền Shizuku bị từ chối");
        v("Status: Activated & Ready (Command Active)", "Trạng thái: Đã kích hoạt và sẵn sàng (Command đang chạy)");
        v("Status: Activated & Ready (Shizuku Active)", "Trạng thái: Đã kích hoạt và sẵn sàng (Shizuku đang chạy)");
        v("Status: Not Activated (Tap to Activate)", "Trạng thái: Chưa kích hoạt (chạm để kích hoạt)");
        v("Status: Checking...", "Trạng thái: Đang kiểm tra...");
        v("Activation Center", "Trung tâm kích hoạt");
        v("Available peripherals", "Thiết bị ngoại vi khả dụng");
        v("My game", "Game của tôi");
        v("＋ Add Game (Max 5)", "＋ Thêm game (tối đa 5)");
        v("Maximum 5 games allowed", "Chỉ được thêm tối đa 5 game");
        v("• No peripherals connected", "• Chưa kết nối thiết bị ngoại vi");
        v("Game removed", "Đã xóa game");
        v("Please activate the Shizuku system before entering the game!", "Vui lòng kích hoạt Shizuku trước khi vào game!");
        v("No apps found", "Không tìm thấy ứng dụng");
        v("🎮 Select Game or App (Max 5)", "🎮 Chọn game hoặc ứng dụng (tối đa 5)");
        v("🔍 Search app...", "🔍 Tìm ứng dụng...");
        v("Game already added", "Game này đã được thêm");
        v("Added: ", "Đã thêm: ");
        v("Error loading apps: ", "Lỗi khi tải ứng dụng: ");
        v("Account & Cloud Sync", "Tài khoản & đồng bộ đám mây");
        v("Email", "Email");
        v("Password (min 6)", "Mật khẩu (tối thiểu 6)");
        v("เข้าสู่ระบบ", "Đăng nhập");
        v("สร้างแอคเคาท์", "Tạo tài khoản");
        v("กรอกอีเมลและรหัสผ่านก่อน", "Hãy nhập email và mật khẩu trước");
        v("กรอกอีเมล และรหัสผ่านอย่างน้อย 6 ตัว", "Nhập email và mật khẩu ít nhất 6 ký tự");
        v("Login สำเร็จ", "Đăng nhập thành công");
        v("สมัครสำเร็จ", "Đăng ký thành công");
        v("Login failed", "Đăng nhập thất bại");
        v("Register failed", "Đăng ký thất bại");
        v("รีเซ็ตรหัส/เปลี่ยนรหัส", "Đặt lại / đổi mật khẩu");
        v("กรอกอีเมลก่อน", "Hãy nhập email trước");
        v("ส่งลิงก์รีเซ็ตรหัสผ่านแล้ว", "Đã gửi liên kết đặt lại mật khẩu");
        v("ส่งไม่สำเร็จ", "Gửi không thành công");
        v("Signed in", "Đã đăng nhập");
        v("(no email)", "(không có email)");
        v("LOGOUT", "ĐĂNG XUẤT");
        v("Logged out", "Đã đăng xuất");
        v("Terminal (Shizuku)", "Terminal (Shizuku)");
        v("Ready for commands... (start Shizuku Service + grant permission first)", "Sẵn sàng nhận lệnh... (chạy Shizuku Service + cấp quyền trước)");
        v("Type a shell command e.g. ls, pwd, dumpsys ...", "Nhập lệnh shell, ví dụ: ls, pwd, dumpsys ...");
        v("Copied", "Đã sao chép");
        v("Unavailable. Start the Shizuku Service and grant permission first (see Activation)", "Không dùng được. Hãy chạy Shizuku Service và cấp quyền trước (xem mục Kích hoạt)");
        v("(no output)", "(không có kết quả)");
        v("[16:9] adjusting screen ratio...", "[16:9] đang chỉnh tỷ lệ màn hình...");
        v("Original screen size restored", "Đã khôi phục kích thước màn hình gốc");
        v("Cannot read the screen size", "Không đọc được kích thước màn hình");
        v("This screen is already 16:9 or wider (", "Màn hình này đã là 16:9 hoặc rộng hơn (");
        v(") no adjustment needed", ") không cần chỉnh");
        v("16:9 set (", "Đã đặt 16:9 (");
        v("If the screen looks odd, press RESET to restore the original", "Nếu màn hình hiển thị lạ, nhấn RESET để khôi phục");
        v("Please select the activation method.", "Vui lòng chọn cách kích hoạt.");
        v("Shizuku Activation", "Kích hoạt bằng Shizuku");
        v("Wireless Activation (ADB)", "Kích hoạt không dây (ADB)");
        v("Wired / Computer Activation", "Kích hoạt qua cáp / máy tính");
        v("Quick Activation (Command)", "Kích hoạt nhanh (Command)");
        v("1. Start Shizuku service", "1. Khởi động dịch vụ Shizuku");
        v("2. Grant permission to use Shizuku", "2. Cấp quyền sử dụng Shizuku");
        v("3. Tap to Activate", "3. Chạm để kích hoạt");
        v("READY", "SẴN SÀNG");
        v("ACTIVATE", "KÍCH HOẠT");
        v("RUN / ALLOW", "CHẠY / CHO PHÉP");
        v("Open Start in the Shizuku app, then come back to this page", "Nhấn Start trong ứng dụng Shizuku rồi quay lại trang này");
        v("Shizuku app not found on this device", "Không tìm thấy ứng dụng Shizuku trên máy");
        v("Please open the Shizuku app yourself", "Vui lòng tự mở ứng dụng Shizuku");
        v("Tap 'Allow' in the Shizuku window", "Chạm 'Cho phép' trong cửa sổ Shizuku");
        v("Start the Shizuku Service in step 1 first", "Hãy khởi động Shizuku Service ở bước 1 trước");
        v("Error requesting permission", "Lỗi khi xin quyền");
        v("Activation Successful!", "Kích hoạt thành công!");
        v("An error occurred", "Đã xảy ra lỗi");
        v("1. Connect device via USB\n2. Enable USB Debugging\n3. Run PC activation command\n\nStatus:", "1. Kết nối thiết bị qua USB\n2. Bật gỡ lỗi USB\n3. Chạy lệnh kích hoạt trên máy tính\n\nTrạng thái:");
        v(" [ ✅ Connected ]", " [ ✅ Đã kết nối ]");
        v(" [ ❌ Not Connected ]", " [ ❌ Chưa kết nối ]");
        v("Connection Successful!", "Kết nối thành công!");
        v("Connection not found", "Không tìm thấy kết nối");
        v("Activation Status", "Trạng thái kích hoạt");
        v("Current Status: Activated & Ready (Command Active)", "Trạng thái hiện tại: Đã kích hoạt và sẵn sàng (Command đang chạy)");
        v("Current Status: Activated & Ready (Shizuku Active)", "Trạng thái hiện tại: Đã kích hoạt và sẵn sàng (Shizuku đang chạy)");
        v("Refresh Status", "Làm mới trạng thái");
        v("Status Refreshed", "Đã làm mới trạng thái");
        v("Deactivate", "Hủy kích hoạt");
        v("Failed to stop the server, try running the activate command again", "Không dừng được server, hãy thử chạy lại lệnh kích hoạt");
        v("A connection is still active", "Vẫn còn một kết nối đang hoạt động");
        v("Deactivated", "Đã hủy kích hoạt");
        v("Please enable the 'Display over other apps' permission before entering the game", "Vui lòng bật quyền 'Hiển thị trên ứng dụng khác' trước khi vào game");
        v("Please enable 'Usage access' permission for the Blue Mouse Pro app", "Vui lòng cấp quyền 'Truy cập dữ liệu sử dụng' cho Blue Mouse Pro");
        v("Cannot launch this app", "Không mở được ứng dụng này");
        v("Welcome to Blue Mouse Pro", "Chào mừng đến với Blue Mouse Pro");
        v("Error launching app", "Lỗi khi mở ứng dụng");
        v("Screen recording", "Ghi màn hình");
        v("Start recording", "Bắt đầu ghi");
        v("Stop recording", "Dừng ghi");
        v("Instant replay: ON", "Phát lại tức thì: BẬT");
        v("Instant replay: OFF", "Phát lại tức thì: TẮT");
        v("Save last clip", "Lưu clip gần nhất");
        v("Replay length (seconds)", "Độ dài clip phát lại (giây)");
        v("Recording hotkeys", "Phím tắt ghi hình");
        v("Record key: ", "Phím ghi: ");
        v("Save clip key: ", "Phím lưu clip: ");
        v("Clear hotkeys", "Xóa phím tắt");
        v("This key is used by a recording hotkey", "Phím này đang dùng làm phím tắt ghi hình");
        v("Saved: Movies/BlueMouse/", "Đã lưu: Movies/BlueMouse/");
        v("Cannot open the screen capture dialog", "Không mở được hộp thoại chụp màn hình");
        v("Screen capture was not allowed", "Chưa được cho phép ghi màn hình");
        v("Cannot start screen capture: ", "Không thể bắt đầu ghi màn hình: ");
        v("Turn Instant replay ON first", "Hãy bật phát lại tức thì trước");
        v("Saving the last clip...", "Đang lưu clip gần nhất...");
        v("Flash Tap (last key wins)", "Flash Tap (phím bấm sau thắng)");
    }
}