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
    }
}
