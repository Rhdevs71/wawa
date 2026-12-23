#!/usr/bin/env python3
"""
WaEnhancer Modular Auto-Repatch Engine
======================================
Menerapkan seluruh paket fitur kustom (overlay & code injections)
ke dalam direktori proyek WaEnhancer secara cerdas, otomatis, dan idempoten.

Penggunaan:
    python repatch.py [--target DIR] [--no-build] [--pack DIR]
"""

import os
import sys
import shutil
import re
import subprocess
import argparse

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
DEFAULT_PACK_DIR = os.path.join(SCRIPT_DIR, "custom_pack")
DEFAULT_TARGET_DIR = os.path.abspath(os.path.join(SCRIPT_DIR, "..", ".."))

def log_info(msg):
    print(f"\033[94m[*] {msg}\033[0m")

def log_success(msg):
    print(f"\033[92m[+] {msg}\033[0m")

def log_warning(msg):
    print(f"\033[93m[!] {msg}\033[0m")

def log_error(msg):
    print(f"\033[91m[-] {msg}\033[0m")

def read_file(path):
    if not os.path.exists(path):
        return ""
    with open(path, "r", encoding="utf-8", errors="ignore") as f:
        return f.read()

def write_file(path, content):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(content)

def read_patch_snippet(patches_dir, snippet_name):
    path = os.path.join(patches_dir, snippet_name)
    if os.path.exists(path):
        return read_file(path).strip()
    return ""

def copy_overlay(overlay_dir, target_dir):
    if not os.path.exists(overlay_dir):
        log_warning(f"Direktori overlay tidak ditemukan: {overlay_dir}")
        return 0

    copied_count = 0
    for root, _, files in os.walk(overlay_dir):
        for file in files:
            src_file = os.path.join(root, file)
            rel_path = os.path.relpath(src_file, overlay_dir)
            # Jangan pernah menimpa local.properties atau git submodule cpp upstream
            rel_norm = rel_path.replace("\\", "/")
            if rel_norm == "local.properties":
                continue
            dest_file = os.path.join(target_dir, rel_path)
            os.makedirs(os.path.dirname(dest_file), exist_ok=True)
            shutil.copy2(src_file, dest_file)
            copied_count += 1
    return copied_count

def patch_manifest(target_dir, patches_dir):
    manifest_path = os.path.join(target_dir, "app", "src", "main", "AndroidManifest.xml")
    if not os.path.exists(manifest_path):
        log_error(f"AndroidManifest.xml tidak ditemukan di {manifest_path}")
        return False

    content = read_file(manifest_path)
    modified = False

    # 1. Injeksi Permissions
    perm_snippet = read_patch_snippet(patches_dir, "manifest_permissions.xml")
    if perm_snippet and "RECEIVE_BOOT_COMPLETED" not in content:
        app_idx = content.find("<application")
        if app_idx != -1:
            content = content[:app_idx] + perm_snippet + "\n\n    " + content[app_idx:]
            modified = True
            log_success("AndroidManifest.xml: Injeksi permissions berhasil.")
    else:
        log_info("AndroidManifest.xml: Permissions sudah ada (skip).")

    # 2. Injeksi Components (Activities, Services, Receivers) - self-healing jika sebelumnya terpotong
    comp_snippet = read_patch_snippet(patches_dir, "manifest_components.xml")
    if comp_snippet:
        if "AutoReplyActivity" not in content:
            end_app_idx = content.rfind("</application>")
            if end_app_idx != -1:
                content = content[:end_app_idx] + "        " + comp_snippet + "\n    " + content[end_app_idx:]
                modified = True
                log_success("AndroidManifest.xml: Injeksi komponen kustom berhasil.")
        elif "AutoSenderAccessibilityService" not in content:
            pattern = r'<activity\s+android:name="\.activities\.AutoReplyActivity"[\s\S]*?(?=\s*</application>)'
            if re.search(pattern, content):
                content = re.sub(pattern, comp_snippet, content, count=1)
                modified = True
                log_success("AndroidManifest.xml: Komponen kustom yang sebelumnya terpotong berhasil dilengkapi.")
        else:
            log_info("AndroidManifest.xml: Komponen kustom sudah lengkap (skip).")

    if modified:
        write_file(manifest_path, content)
    return True

def patch_feature_registry(target_dir, patches_dir):
    reg_path = os.path.join(target_dir, "app", "src", "main", "java", "com", "wmods", "wppenhacer", "xposed", "core", "FeatureRegistry.kt")
    if not os.path.exists(reg_path):
        log_error(f"FeatureRegistry.kt tidak ditemukan di {reg_path}")
        return False

    content = read_file(reg_path)
    modified = False

    # 1. Injeksi Imports
    imports_snippet = read_patch_snippet(patches_dir, "feature_registry_imports.txt")
    if imports_snippet and "AutoReplyHook" not in content:
        # Cari import terakhir
        last_import = content.rfind("import ")
        if last_import != -1:
            end_line = content.find("\n", last_import)
            content = content[:end_line+1] + imports_snippet + "\n" + content[end_line+1:]
            modified = True
            log_success("FeatureRegistry.kt: Injeksi imports kustom berhasil.")
    else:
        log_info("FeatureRegistry.kt: Imports sudah ada (skip).")

    # 2. Injeksi List Items
    items_snippet = read_patch_snippet(patches_dir, "feature_registry_items.txt")
    if items_snippet and "AutoReplyHook::class.java" not in content:
        # Cari penutup listOf( ... )
        # Cari 'val features:'
        feat_idx = content.find("val features:")
        if feat_idx != -1:
            close_paren = content.rfind(")", content.find("listOf(", feat_idx))
            if close_paren != -1:
                # Pastikan ada koma di item sebelumnya
                prev_text = content[:close_paren].rstrip()
                if not prev_text.endswith(","):
                    content = prev_text + ",\n" + items_snippet + "\n    " + content[close_paren:]
                else:
                    content = prev_text + "\n" + items_snippet + "\n    " + content[close_paren:]
                modified = True
                log_success("FeatureRegistry.kt: Injeksi registrasi fitur kustom berhasil.")
    else:
        log_info("FeatureRegistry.kt: Registrasi fitur sudah ada (skip).")

    if modified:
        write_file(reg_path, content)
    return True

def patch_wppcore(target_dir, patches_dir):
    wpp_path = os.path.join(target_dir, "app", "src", "main", "java", "com", "wmods", "wppenhacer", "xposed", "core", "WppCore.kt")
    if not os.path.exists(wpp_path):
        log_error(f"WppCore.kt tidak ditemukan di {wpp_path}")
        return False

    content = read_file(wpp_path)
    wpp_snippet = read_patch_snippet(patches_dir, "wppcore_methods.txt")

    if wpp_snippet and "sendMessageToJid" not in content:
        pattern = r'(@JvmStatic\s+fun sendMessage\(number: String, message: String\)[\s\S]*?)(?=@JvmStatic\s+fun sendReaction)'
        if re.search(pattern, content):
            content = re.sub(pattern, wpp_snippet + "\n\n    ", content, count=1)
            write_file(wpp_path, content)
            log_success("WppCore.kt: Injeksi sendMessageToJid berhasil.")
            return True
        else:
            log_warning("WppCore.kt: Pola sendMessage tidak cocok.")
    else:
        log_info("WppCore.kt: sendMessageToJid sudah ada (skip).")
    return True

def patch_others(target_dir):
    others_path = os.path.join(target_dir, "app", "src", "main", "java", "com", "wmods", "wppenhacer", "xposed", "features", "general", "Others.kt")
    if not os.path.exists(others_path):
        return
    content = read_file(others_path)
    targets = [
        (r'^([ \t]*)booleans\[15708\]\s*=\s*true[^\n]*$', r'\1// [AUTO_PATCH_DISABLED] booleans[15708] = true // new text composer (glitch fix)'),
        (r'^([ \t]*)booleans\[8643\]\s*=\s*true[^\n]*$', r'\1// [AUTO_PATCH_DISABLED] booleans[8643] = true // TextStatusComposerActivityV2 (glitch fix)'),
        (r'^([ \t]*)booleans\[0x351c\]\s*=\s*true[^\n]*$', r'\1// [AUTO_PATCH_DISABLED] booleans[0x351c] = true // new colors style in Text Composer (glitch fix)'),
    ]
    modified = False
    for pattern, repl in targets:
        new_content, count = re.subn(pattern, repl, content, flags=re.MULTILINE)
        if count > 0:
            content = new_content
            modified = True
    if modified:
        write_file(others_path, content)
        log_success("Others.kt: Menonaktifkan 3 flag eksperimen Text Status Composer (glitch fix).")
    else:
        log_info("Others.kt: Flag eksperimen Text Status Composer sudah aman/nonaktif (skip).")

def patch_feature_catalog(target_dir, patches_dir):
    cat_path = os.path.join(target_dir, "app", "src", "main", "java", "com", "wmods", "wppenhacer", "utils", "FeatureCatalog.kt")
    if not os.path.exists(cat_path):
        return True

    content = read_file(cat_path)
    modified = False

    cat_gen = read_patch_snippet(patches_dir, "feature_catalog_general.txt")
    if cat_gen and "auto_reply_enabled" not in content:
        gen_fn = content.find("fun addGeneralFeatures(")
        if gen_fn != -1:
            end_fn = content.find("    private fun", gen_fn)
            if end_fn != -1:
                insert_pos = content.rfind("}", gen_fn, end_fn)
                content = content[:insert_pos] + "        " + cat_gen + "\n    " + content[insert_pos:]
                modified = True
        else:
            # Fallback untuk WaEnhancer 1.7.1+: berada di buildFeatureCatalog sebelum // Status preferences.
            status_anchor = content.find("// Status preferences.")
            if status_anchor != -1:
                content = content[:status_anchor] + cat_gen + "\n\n        " + content[status_anchor:]
                modified = True

    cat_priv = read_patch_snippet(patches_dir, "feature_catalog_privacy.txt")
    if cat_priv and "caller_details_saved_contacts" not in content:
        priv_fn = content.find("fun addPrivacyFeatures(")
        if priv_fn != -1:
            end_fn = content.find("    private fun", priv_fn)
            if end_fn != -1:
                insert_pos = content.rfind("}", priv_fn, end_fn)
                content = content[:insert_pos] + "        " + cat_priv + "\n    " + content[insert_pos:]
                modified = True

    cat_med = read_patch_snippet(patches_dir, "feature_catalog_media.txt")
    if cat_med and "status_video_splitter_enabled" not in content:
        med_fn = content.find("fun addMediaFeatures(")
        if med_fn != -1:
            end_fn = content.find("    private fun", med_fn)
            if end_fn != -1:
                insert_pos = content.rfind("}", med_fn, end_fn)
                content = content[:insert_pos] + "        " + cat_med + "\n    " + content[insert_pos:]
                modified = True

    if modified:
        write_file(cat_path, content)
        log_success("FeatureCatalog.kt: Injeksi entri katalog pencarian berhasil.")
    else:
        log_info("FeatureCatalog.kt: Entri katalog pencarian sudah ada (skip).")
    return True

def patch_fragments(target_dir, patches_dir):
    # GeneralFragment
    gen_path = os.path.join(target_dir, "app", "src", "main", "java", "com", "wmods", "wppenhacer", "ui", "fragments", "GeneralFragment.kt")
    if os.path.exists(gen_path):
        content = read_file(gen_path)
        gen_snippet = read_patch_snippet(patches_dir, "general_fragment_listeners.txt")
        if gen_snippet and "open_auto_reply_rules" not in content:
            pos = content.find("startStickerRestore()")
            if pos != -1:
                line_end = content.find("}", pos)
                if line_end != -1:
                    content = content[:line_end+1] + "\n" + gen_snippet + content[line_end+1:]
                    write_file(gen_path, content)
                    log_success("GeneralFragment.kt: Injeksi click listeners berhasil.")

    # MediaFragment
    med_path = os.path.join(target_dir, "app", "src", "main", "java", "com", "wmods", "wppenhacer", "ui", "fragments", "MediaFragment.kt")
    if os.path.exists(med_path):
        content = read_file(med_path)
        mod = False
        med_snippet = read_patch_snippet(patches_dir, "media_fragment_listeners.txt")
        if med_snippet and "call_recording_settings" not in content:
            pos = content.find("override fun onCreatePreferences(")
            if pos != -1:
                brace_pos = content.find("{", pos)
                if brace_pos != -1:
                    content = content[:brace_pos+1] + "\n" + med_snippet + content[brace_pos+1:]
                    mod = True
        disabled_line = 'findPreference<Preference>("video_call_screen_rec")?.isEnabled = false'
        if disabled_line in content:
            content = re.sub(r'[ \t]*findPreference<Preference>\("video_call_screen_rec"\)\?\.isEnabled\s*=\s*false\r?\n?', '', content)
            mod = True
        if mod:
            write_file(med_path, content)
            log_success("MediaFragment.kt: Listener & aktivasi video_call_screen_rec diterapkan.")
        else:
            log_info("MediaFragment.kt: Sudah diperbarui (skip).")

def patch_unobfuscator(target_dir):
    unob_path = os.path.join(target_dir, "app", "src", "main", "java", "com", "wmods", "wppenhacer", "xposed", "core", "devkit", "Unobfuscator.kt")
    if not os.path.exists(unob_path):
        return
    content = read_file(unob_path)
    if "fun loadStanzaWriterMethod(" in content:
        log_info("Unobfuscator.kt: loadStanzaWriterMethod sudah ada (skip).")
        return

    snippet = '''    @Throws(Exception::class)
    @JvmStatic
    fun loadStanzaWriterMethod(classLoader: ClassLoader): Method {
        return UnobfuscatorCache.getInstance().getMethod(classLoader) {
            val protocolTreeNodeClass = loadProtocolTreeNodeClass(classLoader)
            bridge.findMethod {
                matcher {
                    paramTypes(protocolTreeNodeClass.name, "int")
                    returnType = "void"
                    addInvoke("Ljava/util/zip/DeflaterOutputStream;-><init>(Ljava/io/OutputStream;)V")
                }
            }.singleOrNull()?.getMethodInstance(classLoader)
                ?: throw Exception("Stanza writer method not found")
        }
    }

'''
    anchor = "    @Throws(Exception::class)\n\n    @JvmStatic\n    fun loadProtocolTreeNodeClass("
    alt_anchor = "    fun loadProtocolTreeNodeClass("
    pos = content.find(anchor)
    if pos == -1:
        pos = content.find(alt_anchor)
        if pos != -1:
            # Cari baris @JvmStatic / @Throws sebelumnya jika ada
            line_start = content.rfind("\n", 0, pos) + 1
            pos = line_start
    if pos != -1:
        content = content[:pos] + snippet + content[pos:]
        write_file(unob_path, content)
        log_success("Unobfuscator.kt: Injeksi loadStanzaWriterMethod berhasil.")
    else:
        log_warning("Unobfuscator.kt: Anchor loadProtocolTreeNodeClass tidak ditemukan.")

def patch_gradle(target_dir):
    gradle_path = os.path.join(target_dir, "app", "build.gradle.kts")
    if not os.path.exists(gradle_path):
        return
    content = read_file(gradle_path)
    old_hash_pattern = '.standardOutput.asText.map { it.trim().uppercase(Locale.getDefault()).substring(0,8) }.getOrElse("UNKNOWN")'
    new_hash_block = '''.standardOutput.asText.map {
    val text = it.trim().uppercase(Locale.getDefault())
    if (text.length >= 8) text.substring(0, 8) else "SNAPSHOT"
}.getOrElse("UNKNOWN")'''
    if old_hash_pattern in content:
        content = content.replace(old_hash_pattern, new_hash_block)
        write_file(gradle_path, content)
        log_success("build.gradle.kts: Pengamanan ekstraksi git commit hash diterapkan.")
    else:
        log_info("build.gradle.kts: Konfigurasi build sudah aman (skip).")

def patch_preferences_xml(target_dir, patches_dir):
    # 1. fragment_media.xml
    f_med = os.path.join(target_dir, "app", "src", "main", "res", "xml", "fragment_media.xml")
    if os.path.exists(f_med):
        c = read_file(f_med)
        mod = False
        v_split = read_patch_snippet(patches_dir, "media_video_splitter.xml")
        if v_split and "status_video_splitter_enabled" not in c:
            anchor = 'app:title="@string/title_video">'
            pos = c.find(anchor)
            if pos != -1:
                c = c[:pos + len(anchor)] + "\n\n        " + v_split + c[pos + len(anchor):]
                mod = True
        v_change = read_patch_snippet(patches_dir, "media_voice_changer.xml")
        if v_change and "voice_changer_enabled" not in c:
            anchor = 'app:title="@string/title_audio">'
            pos = c.find(anchor)
            if pos != -1:
                c = c[:pos + len(anchor)] + "\n\n        " + v_change + c[pos + len(anchor):]
                mod = True
        m_clean = read_patch_snippet(patches_dir, "media_cleaner_category.xml")
        if m_clean and "media_cleaner_category" not in c:
            end_pos = c.rfind("</PreferenceScreen>")
            if end_pos != -1:
                c = c[:end_pos] + "    " + m_clean + "\n\n" + c[end_pos:]
                mod = True
        vrec_pattern = re.compile(
            r'<rikka\.material\.preference\.MaterialSwitchPreference\s+'
            r'android:enabled="false"\s+'
            r'app:key="video_call_screen_rec"\s+'
            r'app:summary="@string/coming_soon"\s+'
            r'app:title="@string/video_call_screen_rec"\s*/>'
        )
        vrec_replacement = '''<rikka.material.preference.MaterialSwitchPreference
            app:key="video_call_screen_rec"
            app:summary="@string/video_call_screen_rec_summary"
            app:title="@string/video_call_screen_rec" />

        <ListPreference
            app:dependency="video_call_screen_rec"
            app:entries="@array/video_call_screen_mode_entries"
            app:entryValues="@array/video_call_screen_mode_values"
            app:defaultValue="1"
            app:key="video_call_screen_mode"
            app:summary="%s"
            app:title="@string/video_call_recording_mode" />'''
        if vrec_pattern.search(c):
            c = vrec_pattern.sub(vrec_replacement, c, count=1)
            mod = True
        if mod:
            write_file(f_med, c)
            log_success("fragment_media.xml: Injeksi & pembaruan preference media berhasil.")

    # 2. preference_general_home.xml
    f_home = os.path.join(target_dir, "app", "src", "main", "res", "xml", "preference_general_home.xml")
    if os.path.exists(f_home):
        c = read_file(f_home)
        h_prem = read_patch_snippet(patches_dir, "home_wa_premium.xml")
        if h_prem and "pref_wa_premium" not in c:
            anchor = 'app:title="@string/general">'
            pos = c.find(anchor)
            if pos != -1:
                c = c[:pos + len(anchor)] + "\n\n        " + h_prem + c[pos + len(anchor):]
                write_file(f_home, c)
                log_success("preference_general_home.xml: Injeksi preference premium berhasil.")

    # 3. preference_general_conversation.xml
    f_conv = os.path.join(target_dir, "app", "src", "main", "res", "xml", "preference_general_conversation.xml")
    if os.path.exists(f_conv):
        c = read_file(f_conv)
        mod = False
        c_fake = read_patch_snippet(patches_dir, "conversation_fake_chat.xml")
        if c_fake and "fake_chat_editor_enabled" not in c:
            anchor = 'app:title="@string/copy_selection_message_title" />'
            pos = c.find(anchor)
            if pos != -1:
                c = c[:pos + len(anchor)] + "\n\n        " + c_fake + c[pos + len(anchor):]
                mod = True
        c_auto = read_patch_snippet(patches_dir, "conversation_auto_reply_scheduler.xml")
        if c_auto and "auto_reply_category" not in c:
            end_pos = c.rfind("</PreferenceScreen>")
            if end_pos != -1:
                c = c[:end_pos] + "    " + c_auto + "\n\n" + c[end_pos:]
                mod = True
        if mod:
            write_file(f_conv, c)
            log_success("preference_general_conversation.xml: Injeksi auto-reply & scheduler berhasil.")

    # 4. fragment_privacy.xml
    f_priv = os.path.join(target_dir, "app", "src", "main", "res", "xml", "fragment_privacy.xml")
    if os.path.exists(f_priv):
        c = read_file(f_priv)
        p_blur = read_patch_snippet(patches_dir, "privacy_auto_blur_panic.xml")
        if p_blur and "auto_blur_panic_category" not in c:
            end_pos = c.rfind("</PreferenceScreen>")
            if end_pos != -1:
                c = c[:end_pos] + "    " + p_blur + "\n\n" + c[end_pos:]
                write_file(f_priv, c)
                log_success("fragment_privacy.xml: Injeksi auto-blur panic berhasil.")

def patch_resources(target_dir, patches_dir):
    def inject_before_resources_tag(file_path, snippet, search_check):
        if not os.path.exists(file_path) or not snippet:
            return
        c = read_file(file_path)
        if search_check in c:
            log_info(f"{os.path.basename(file_path)}: Resource '{search_check}' sudah ada (skip).")
            return
        end_pos = c.rfind("</resources>")
        if end_pos != -1:
            c = c[:end_pos] + "\n    " + snippet + "\n" + c[end_pos:]
            write_file(file_path, c)
            log_success(f"{os.path.basename(file_path)}: Injeksi resource berhasil.")

    inject_before_resources_tag(
        os.path.join(target_dir, "app", "src", "main", "res", "values", "strings.xml"),
        read_patch_snippet(patches_dir, "custom_strings_en.xml"),
        "auto_blur_panic_category"
    )
    inject_before_resources_tag(
        os.path.join(target_dir, "app", "src", "main", "res", "values-in", "strings.xml"),
        read_patch_snippet(patches_dir, "custom_strings_in.xml"),
        "auto_blur_panic_category"
    )
    inject_before_resources_tag(
        os.path.join(target_dir, "app", "src", "main", "res", "values-id", "strings.xml"),
        read_patch_snippet(patches_dir, "custom_strings_id.xml"),
        "auto_blur_panic_category"
    )
    inject_before_resources_tag(
        os.path.join(target_dir, "app", "src", "main", "res", "values", "arrays.xml"),
        read_patch_snippet(patches_dir, "custom_arrays.xml"),
        "auto_blur_panic_trigger_entries"
    )
    inject_before_resources_tag(
        os.path.join(target_dir, "app", "src", "main", "res", "values", "colors.xml"),
        read_patch_snippet(patches_dir, "custom_colors.xml"),
        "Theme & Layout Colors"
    )
    inject_before_resources_tag(
        os.path.join(target_dir, "app", "src", "main", "res", "values", "styles.xml"),
        read_patch_snippet(patches_dir, "custom_styles.xml"),
        "CustomBottomNavStyle"
    )

def run_gradle_build(target_dir):
    log_info("Menjalankan kompilasi verifikasi Gradle (assembleWhatsappDebug)...")
    gradle_cmd = os.path.join(target_dir, "gradlew.bat" if os.name == "nt" else "gradlew")
    if not os.path.exists(gradle_cmd):
        log_error(f"Gradle wrapper tidak ditemukan di {gradle_cmd}")
        return False

    cmd = [gradle_cmd, "assembleWhatsappDebug", "-Pminify=false"]
    res = subprocess.run(cmd, cwd=target_dir)
    return res.returncode == 0

def main():
    parser = argparse.ArgumentParser(description="WaEnhancer Modular Auto-Repatch Engine")
    parser.add_argument("--target", "-t", default=DEFAULT_TARGET_DIR, help="Target WaEnhancer directory to patch")
    parser.add_argument("--pack", "-p", default=DEFAULT_PACK_DIR, help="Path to custom_pack directory")
    parser.add_argument("--no-build", action="store_true", help="Skip running Gradle assembleWhatsappDebug")
    parser.add_argument("--skip-local-props", action="store_true", help="Skip generating local.properties (for CI/Linux)")
    args = parser.parse_args()

    target_dir = os.path.abspath(args.target)
    pack_dir = os.path.abspath(args.pack)
    overlay_dir = os.path.join(pack_dir, "overlay")
    patches_dir = os.path.join(pack_dir, "patches")

    print("\033[96m==========================================================")
    print(" WaEnhancer Modular Auto-Repatch Engine")
    print("==========================================================\033[0m")
    log_info(f"Target Directory : {target_dir}")
    log_info(f"Custom Pack Dir  : {pack_dir}")

    if not os.path.exists(target_dir):
        log_error(f"Target directory does not exist: {target_dir}")
        sys.exit(1)

    # 0. Setup local.properties only on local Windows if ANDROID_HOME/ANDROID_SDK_ROOT not set
    local_prop = os.path.join(target_dir, "local.properties")
    has_env_sdk = bool(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT"))
    if not args.skip_local_props and not os.path.exists(local_prop) and not has_env_sdk:
        default_win_sdk = r"C:\Users\Administrator\AppData\Local\Android\Sdk"
        if os.name == "nt" and os.path.isdir(default_win_sdk):
            sdk_path = default_win_sdk.replace("\\", "\\\\")
            write_file(local_prop, f"sdk.dir={sdk_path}\n")
            log_success("local.properties: Dibuat otomatis untuk Android SDK.")

    # 1. Overlay files
    print("\n\033[93m[1/3] Menerapkan berkas mandiri (Overlay)...\033[0m")
    copied = copy_overlay(overlay_dir, target_dir)
    log_success(f"Berhasil menyalin {copied} berkas overlay ke target.")

    # 2. Smart Injections
    print("\n\033[93m[2/3] Menyuntikkan patch kode cerdas (Injections)...\033[0m")
    patch_manifest(target_dir, patches_dir)
    patch_feature_registry(target_dir, patches_dir)
    patch_wppcore(target_dir, patches_dir)
    patch_unobfuscator(target_dir)
    patch_others(target_dir)
    patch_feature_catalog(target_dir, patches_dir)
    patch_fragments(target_dir, patches_dir)
    patch_gradle(target_dir)
    patch_preferences_xml(target_dir, patches_dir)
    patch_resources(target_dir, patches_dir)

    print("\n\033[92m[+] Seluruh fitur kustom berhasil disinkronkan & di-patch!\033[0m")

    # 3. Build & Verify
    if not args.no_build:
        print("\n\033[93m[3/3] Melakukan verifikasi kompilasi build...\033[0m")
        success = run_gradle_build(target_dir)
        if success:
            log_success("BUILD BERHASIL! Seluruh fitur kustom terkompilasi sempurna.")
        else:
            log_error("BUILD GAGAL! Silakan periksa log kompilasi di atas.")
            sys.exit(1)
    else:
        log_info("Verifikasi build dilewati (--no-build).")

    print("\n\033[96m==========================================================")
    print(" Auto-Repatch Selesai dengan Sukses!")
    print("==========================================================\033[0m")

if __name__ == "__main__":
    main()
