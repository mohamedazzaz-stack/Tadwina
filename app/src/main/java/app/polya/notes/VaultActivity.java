package app.polya.notes;

import static app.polya.notes.AppLanguage.t;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.fragment.app.FragmentActivity;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import javax.crypto.Cipher;

public final class VaultActivity extends FragmentActivity {
    private static final int EXPORT=51, IMPORT=52;
    private static final long IDLE_MS=60_000, CLIPBOARD_MS=20_000;
    private static final String ALL="ALL";
    private static final Handler CLIP=new Handler(Looper.getMainLooper());
    private static Runnable clipboardClear;

    private interface Work { Object run() throws Exception; }

    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable idleLock=this::lockNow;
    private final Set<String> revealed=new HashSet<>();
    private Design d;
    private VaultStore store;
    private LinearLayout root, listBox;
    private Dialog openDialog;
    private BiometricPrompt prompt;
    private String category=ALL, query="";
    private boolean promptTried, busy;

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(AppLanguage.localize(base)); }

    @Override protected void onCreate(Bundle saved) {
        // Block screenshots and the recent-apps preview before anything is drawn.
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE,WindowManager.LayoutParams.FLAG_SECURE);
        super.onCreate(saved);
        d=ModuleUi.design(this);
        store=new VaultStore(this);
        root=ModuleUi.screen(this,d);
        render();
    }

    @Override public void onBackPressed() { ModuleUi.backFromPage(this); }

    @Override protected void onStop() {
        lockNow();
        super.onStop();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(idleLock);
        if (store!=null) store.lock();
        super.onDestroy();
    }

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        if (store!=null && store.unlocked()) resetIdle();
    }

    private int dp(float value) { return d.dp(value); }

    private void resetIdle() {
        handler.removeCallbacks(idleLock);
        handler.postDelayed(idleLock,IDLE_MS);
    }

    /** Wipes the key and decrypted entries, closes dialogs and returns to the unlock screen. */
    private void lockNow() {
        handler.removeCallbacks(idleLock);
        if (prompt!=null) { try { prompt.cancelAuthentication(); } catch (RuntimeException ignored) {} }
        if (openDialog!=null && openDialog.isShowing()) openDialog.dismiss();
        openDialog=null;
        boolean was=store!=null && store.unlocked();
        if (store!=null) store.lock();
        revealed.clear();
        promptTried=false;
        if (was && root!=null) render();
    }

    private void present(Dialog dialog,View panel,boolean keyboard) {
        openDialog=dialog;
        ModuleUi.show(this,d,dialog,panel,keyboard);
    }

    private void sheet(String title,ModuleUi.Choice... rows) {
        openDialog=ModuleUi.sheet(this,d,title,rows);
    }

    private void toast(int id) { Toast.makeText(this,t(id),Toast.LENGTH_SHORT).show(); }

    private void async(Work work,BiConsumer<Object,Exception> done) {
        busy=true;
        new Thread(() -> {
            Object result=null;
            Exception failure=null;
            try { result=work.run(); } catch (Exception error) { failure=error; }
            Object value=result;
            Exception problem=failure;
            runOnUiThread(() -> {
                busy=false;
                if (!isDestroyed()) done.accept(value,problem);
            });
        }).start();
    }

    private static char[] chars(EditText field) {
        int length=field.length();
        char[] data=new char[length];
        field.getText().getChars(0,length,data,0);
        return data;
    }

    // ------------------------------------------------------------------ screens

    private void render() {
        root.removeAllViews();
        listBox=null;
        if (!store.exists()) setupScreen();
        else if (!store.unlocked()) lockedScreen();
        else dashboard();
        if (ModuleUi.modern) root.addView(ModuleUi.bottomNav(this,d,"vault"),new LinearLayout.LayoutParams(-1,-2));
        root.requestApplyInsets();
    }

    private LinearLayout centered() {
        ScrollView scroll=new ScrollView(d.context);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body=d.column();
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(dp(24),dp(30),dp(24),dp(24));
        scroll.addView(body,new ScrollView.LayoutParams(-1,-2));
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        return body;
    }

    private void lockBadge(LinearLayout body,String icon) {
        FrameLayout badge=new FrameLayout(d.context);
        badge.setBackground(d.shape(Themes.mix(d.defaultCard(),ModuleUi.coral(),.16f),40,0));
        Design.Glyph glyph=new Design.Glyph(d.context,icon,ModuleUi.coral());
        glyph.scale=38;
        badge.addView(glyph,new FrameLayout.LayoutParams(dp(80),dp(80),Gravity.CENTER));
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(dp(80),dp(80));
        params.bottomMargin=dp(18);
        body.addView(badge,params);
    }

    private TextView error(LinearLayout body) {
        TextView message=d.label("",14,d.danger,Design.MEDIUM);
        message.setGravity(Gravity.CENTER);
        message.setPadding(0,dp(10),0,dp(2));
        message.setVisibility(View.GONE);
        body.addView(message,new LinearLayout.LayoutParams(-1,-2));
        return message;
    }

    private static void show(TextView message,String text) {
        message.setText(text);
        message.setVisibility(View.VISIBLE);
    }

    /** Masked by default, with an eye button inside the field. */
    private ModuleUi.PasswordInput secret(String hint) {
        return ModuleUi.passwordInput(d,hint,"");
    }

    private void setupScreen() {
        root.addView(ModuleUi.pageHeader(this,d,t(R.string.vault_title)),new LinearLayout.LayoutParams(-1,-2));
        LinearLayout body=centered();
        lockBadge(body,"lock");
        TextView intro=d.label(t(R.string.vault_setup_intro),15,d.muted,Design.SANS);
        intro.setGravity(Gravity.CENTER);
        intro.setLineSpacing(dp(3),1f);
        body.addView(intro,new LinearLayout.LayoutParams(-1,-2));
        ModuleUi.PasswordInput firstInput=secret(t(R.string.vault_master)), secondInput=secret(t(R.string.vault_master_confirm));
        EditText first=firstInput.edit, second=secondInput.edit;
        second.setImeOptions(EditorInfo.IME_ACTION_DONE);
        LinearLayout.LayoutParams fieldParams=new LinearLayout.LayoutParams(-1,-2);
        fieldParams.topMargin=dp(18);
        body.addView(firstInput.view,fieldParams);
        LinearLayout.LayoutParams secondParams=new LinearLayout.LayoutParams(-1,-2);
        secondParams.topMargin=dp(10);
        body.addView(secondInput.view,secondParams);
        TextView message=error(body);
        Runnable create=() -> {
            if (busy) return;
            char[] one=chars(first), two=chars(second);
            if (one.length<8) { show(message,t(R.string.vault_too_short)); VaultCrypto.wipe(one); VaultCrypto.wipe(two); return; }
            if (!Arrays.equals(one,two)) { show(message,t(R.string.vault_mismatch)); VaultCrypto.wipe(one); VaultCrypto.wipe(two); return; }
            VaultCrypto.wipe(two);
            async(() -> { store.create(one); return Boolean.TRUE; }, (result,failure) -> {
                VaultCrypto.wipe(one);
                first.setText(""); second.setText("");
                if (failure!=null) { show(message,t(R.string.vault_failed)); return; }
                render();
                resetIdle();
            });
        };
        second.setOnEditorActionListener((view,action,event) -> { create.run(); return true; });
        LinearLayout.LayoutParams buttonParams=new LinearLayout.LayoutParams(-1,-2);
        buttonParams.topMargin=dp(18);
        body.addView(ModuleUi.primary(d,t(R.string.vault_create),create),buttonParams);
    }

    private void lockedScreen() {
        Design.Glyph more=d.button("more",t(R.string.vault_menu),Color.WHITE,() ->
            sheet(t(R.string.vault_title),importChoice()));
        more.scale=22;
        root.addView(ModuleUi.pageHeader(this,d,t(R.string.vault_title),more),new LinearLayout.LayoutParams(-1,-2));
        LinearLayout body=centered();
        lockBadge(body,"lock");
        ModuleUi.PasswordInput masterInput=secret(t(R.string.vault_master));
        EditText master=masterInput.edit;
        master.setImeOptions(EditorInfo.IME_ACTION_DONE);
        body.addView(masterInput.view,new LinearLayout.LayoutParams(-1,-2));
        TextView message=error(body);
        Runnable unlock=() -> {
            if (busy) return;
            char[] password=chars(master);
            if (password.length==0) return;
            async(() -> store.unlock(password), (result,failure) -> {
                VaultCrypto.wipe(password);
                if (failure!=null) { show(message,t(R.string.vault_invalid_file)); return; }
                if (Boolean.TRUE.equals(result)) {
                    master.setText("");
                    render();
                    resetIdle();
                } else {
                    master.setText("");
                    show(message,t(R.string.vault_wrong));
                }
            });
        };
        master.setOnEditorActionListener((view,action,event) -> { unlock.run(); return true; });
        LinearLayout.LayoutParams buttonParams=new LinearLayout.LayoutParams(-1,-2);
        buttonParams.topMargin=dp(14);
        body.addView(ModuleUi.primary(d,t(R.string.vault_unlock),unlock),buttonParams);
        if (VaultBiometric.available(this) && VaultBiometric.stored(this)!=null) {
            LinearLayout finger=d.row();
            finger.setGravity(Gravity.CENTER);
            finger.setPadding(dp(14),dp(10),dp(14),dp(10));
            finger.setBackground(d.shape(d.defaultCard(),26,d.cardBorder()));
            Design.Glyph glyph=new Design.Glyph(d.context,"fingerprint",ModuleUi.teal(d));
            glyph.scale=22;
            finger.addView(glyph,new LinearLayout.LayoutParams(dp(28),dp(28)));
            TextView label=d.label(t(R.string.vault_unlock_fingerprint),15,d.text,Design.MEDIUM);
            label.setPadding(dp(8),0,0,0);
            finger.addView(label,new LinearLayout.LayoutParams(-2,-2));
            d.press(finger,.97f);
            finger.setOnClickListener(v -> biometricUnlock());
            LinearLayout.LayoutParams fingerParams=new LinearLayout.LayoutParams(-1,-2);
            fingerParams.topMargin=dp(12);
            body.addView(finger,fingerParams);
            if (!promptTried) {
                promptTried=true;
                handler.post(this::biometricUnlock);
            }
        }
    }

    private void dashboard() {
        Design.Glyph generator=d.button("repeat",t(R.string.vault_generator),Color.WHITE,() -> generator(null));
        generator.scale=22;
        Design.Glyph lock=d.button("lock",t(R.string.vault_lock_now),Color.WHITE,this::lockNow);
        lock.scale=22;
        Design.Glyph more=d.button("more",t(R.string.vault_menu),Color.WHITE,this::menu);
        more.scale=22;
        root.addView(ModuleUi.pageHeader(this,d,t(R.string.vault_title),generator,lock,more),new LinearLayout.LayoutParams(-1,-2));

        EditText search=ModuleUi.field(d,t(R.string.vault_search),query,InputType.TYPE_CLASS_TEXT);
        search.setSingleLine(true);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) {}
            @Override public void afterTextChanged(Editable s) { query=s.toString(); refreshList(); }
        });
        LinearLayout.LayoutParams searchParams=new LinearLayout.LayoutParams(-1,-2);
        searchParams.setMargins(dp(12),dp(12),dp(12),0);
        root.addView(search,searchParams);

        HorizontalScrollView chips=new HorizontalScrollView(d.context);
        chips.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow=d.row();
        chipRow.setPadding(dp(12),dp(10),dp(12),dp(6));
        chips.addView(chipRow);
        if (!category.equals(ALL) && !store.groups.containsKey(category)) category=ALL;
        ArrayList<String> keys=new ArrayList<>();
        keys.add(ALL);
        keys.addAll(store.groups.keySet());
        for (String key:keys) {
            TextView chip=ModuleUi.chip(d,categoryName(key),key.equals(category),() -> { category=key; render(); });
            if (!key.equals(ALL)) chip.setOnLongClickListener(v -> { groupMenu(key); return true; });
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-2,-2);
            params.setMarginEnd(dp(8));
            chipRow.addView(chip,params);
        }
        TextView addGroup=ModuleUi.chip(d,"＋ "+t(R.string.vault_group_new),false,() -> newGroup(null));
        chipRow.addView(addGroup,new LinearLayout.LayoutParams(-2,-2));
        root.addView(chips,new LinearLayout.LayoutParams(-1,-2));

        FrameLayout stage=new FrameLayout(d.context);
        ScrollView scroll=new ScrollView(d.context);
        scroll.setVerticalScrollBarEnabled(false);
        listBox=d.column();
        listBox.setPadding(dp(10),dp(2),dp(10),dp(90));
        scroll.addView(listBox,new ScrollView.LayoutParams(-1,-2));
        stage.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        Design.Glyph plus=d.button("plus",t(R.string.vault_add),Color.WHITE,() -> editor(null));
        plus.scale=28;
        plus.setBackground(d.shape(ModuleUi.coral(),28,0));
        plus.setElevation(dp(5));
        FrameLayout.LayoutParams plusParams=new FrameLayout.LayoutParams(dp(58),dp(58),Gravity.BOTTOM|Gravity.END);
        plusParams.setMargins(dp(16),dp(16),dp(18),dp(18));
        stage.addView(plus,plusParams);
        root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        refreshList();
    }

    private String categoryName(String key) {
        if (key.equals(ALL)) return t(R.string.vault_cat_all);
        String custom=store.groups.get(key);
        if (custom!=null && !custom.isEmpty()) return custom;
        switch (key) {
            case VaultItem.GENERAL: return t(R.string.vault_cat_general);
            case VaultItem.SOCIAL: return t(R.string.vault_cat_social);
            case VaultItem.FINANCE: return t(R.string.vault_cat_finance);
            case VaultItem.WORK: return t(R.string.vault_cat_work);
            default: return custom==null ? t(R.string.vault_cat_general) : key;
        }
    }

    /** Adds a custom group; {@code created} receives its id so the editor can select it. */
    private void newGroup(Consumer<String> created) {
        openDialog=ModuleUi.input(this,d,t(R.string.vault_group_new),t(R.string.vault_group_name),"",name -> {
            String id=store.addGroup(name.length()>60 ? name.substring(0,60) : name);
            saveStore();
            if (created!=null) created.accept(id);
            else { category=id; render(); }
        });
    }

    private void groupMenu(String id) {
        sheet(categoryName(id),
            new ModuleUi.Choice("edit",t(R.string.ui_rename),false,() ->
                openDialog=ModuleUi.input(this,d,t(R.string.ui_rename),t(R.string.vault_group_name),categoryName(id),name -> {
                    store.renameGroup(id,name.length()>60 ? name.substring(0,60) : name);
                    saveStore();
                    render();
                })),
            new ModuleUi.Choice("trash",t(R.string.vault_group_delete),true,() ->
                openDialog=ModuleUi.confirm(this,d,t(R.string.vault_group_delete),t(R.string.vault_group_delete_detail),t(R.string.ui_delete),() -> {
                    store.deleteGroup(id);
                    saveStore();
                    if (category.equals(id)) category=ALL;
                    render();
                })));
    }

    private void refreshList() {
        if (listBox==null) return;
        listBox.removeAllViews();
        String needle=query.trim().toLowerCase(Locale.ROOT);
        ArrayList<VaultItem> shown=new ArrayList<>();
        for (VaultItem item:store.items) {
            if (!category.equals(ALL) && !category.equals(item.category)) continue;
            if (!needle.isEmpty() && !(item.title.toLowerCase(Locale.ROOT).contains(needle)
                || item.username.toLowerCase(Locale.ROOT).contains(needle)
                || item.url.toLowerCase(Locale.ROOT).contains(needle))) continue;
            shown.add(item);
        }
        Collections.sort(shown,(first,second) -> first.title.compareToIgnoreCase(second.title));
        if (shown.isEmpty()) {
            TextView empty=d.label(t(R.string.vault_empty),16,d.muted,Design.SANS);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(20),dp(60),dp(20),dp(20));
            listBox.addView(empty,new LinearLayout.LayoutParams(-1,-2));
            return;
        }
        for (VaultItem item:shown) {
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
            params.setMargins(0,dp(3),0,dp(5));
            listBox.addView(card(item),params);
        }
    }

    private View card(VaultItem item) {
        LinearLayout box=d.column();
        box.setPadding(dp(14),dp(12),dp(6),dp(10));
        box.setBackground(d.cardBox(d.defaultCard(),16,d.cardBorder()));
        LinearLayout top=d.row();
        TextView title=d.label(item.title.isEmpty() ? t(R.string.ui_untitled) : item.title,16,d.text,Design.MEDIUM);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        if (store.groups.containsKey(item.category)) {
            TextView tag=d.label(categoryName(item.category),11.5f,ModuleUi.teal(d),Design.MEDIUM);
            tag.setPadding(dp(9),dp(3),dp(9),dp(3));
            tag.setBackground(d.shape(Themes.mix(d.defaultCard(),ModuleUi.teal(d),.14f),11,0));
            LinearLayout.LayoutParams tagParams=new LinearLayout.LayoutParams(-2,-2);
            tagParams.setMarginEnd(dp(8));
            top.addView(tag,tagParams);
        }
        box.addView(top,new LinearLayout.LayoutParams(-1,-2));

        if (!item.username.isEmpty()) {
            LinearLayout line=d.row();
            TextView user=d.label(item.username,14,d.muted,Design.SANS);
            user.setMaxLines(1);
            user.setEllipsize(android.text.TextUtils.TruncateAt.END);
            line.addView(user,new LinearLayout.LayoutParams(0,-2,1));
            Design.Glyph copy=d.button("copy",t(R.string.vault_copy_username),d.muted,() -> copy(item.username));
            copy.scale=17;
            line.addView(copy,new LinearLayout.LayoutParams(dp(42),dp(40)));
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
            params.topMargin=dp(2);
            box.addView(line,params);
        }
        LinearLayout line=d.row();
        boolean visible=revealed.contains(item.id);
        TextView password=d.label(visible ? item.password : "••••••••••",15,d.text,Typeface.MONOSPACE);
        password.setMaxLines(1);
        password.setEllipsize(android.text.TextUtils.TruncateAt.END);
        line.addView(password,new LinearLayout.LayoutParams(0,-2,1));
        Design.Glyph eye=d.button(visible ? "eye-off" : "eye",t(visible ? R.string.vault_hide : R.string.vault_show),d.muted,() -> {
            if (!revealed.remove(item.id)) revealed.add(item.id);
            refreshList();
        });
        eye.scale=18;
        line.addView(eye,new LinearLayout.LayoutParams(dp(42),dp(40)));
        Design.Glyph copyPassword=d.button("copy",t(R.string.vault_copy_password),ModuleUi.coral(),() -> copy(item.password));
        copyPassword.scale=17;
        line.addView(copyPassword,new LinearLayout.LayoutParams(dp(42),dp(40)));
        LinearLayout.LayoutParams lineParams=new LinearLayout.LayoutParams(-1,-2);
        lineParams.topMargin=dp(2);
        box.addView(line,lineParams);
        d.press(box,.985f);
        box.setOnClickListener(v -> editor(item));
        return box;
    }

    private void menu() {
        ArrayList<ModuleUi.Choice> rows=new ArrayList<>();
        rows.add(new ModuleUi.Choice("download",t(R.string.vault_export),false,() -> {
            Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,"tadwina-vault.tdvn");
            startActivityForResult(intent,EXPORT);
        }));
        rows.add(importChoice());
        rows.add(new ModuleUi.Choice("lock",t(R.string.vault_change_master),false,this::changeMaster));
        if (VaultBiometric.available(this)) {
            boolean enabled=VaultBiometric.stored(this)!=null;
            rows.add(new ModuleUi.Choice("fingerprint",t(enabled ? R.string.vault_bio_disable : R.string.vault_bio_enable),false,() -> {
                if (enabled) { VaultBiometric.clear(this); toast(R.string.vault_bio_disabled); }
                else enableBiometric();
            }));
        }
        rows.add(new ModuleUi.Choice("unlock",t(R.string.vault_lock_now),false,this::lockNow));
        sheet(t(R.string.vault_title),rows.toArray(new ModuleUi.Choice[0]));
    }

    private ModuleUi.Choice importChoice() {
        return new ModuleUi.Choice("share",t(R.string.vault_import),false,() ->
            openDialog=ModuleUi.confirm(this,d,t(R.string.vault_import_title),t(R.string.vault_import_detail),t(R.string.vault_import_action),() -> {
                Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                startActivityForResult(intent,IMPORT);
            }));
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (result!=RESULT_OK || data==null || data.getData()==null) return;
        Uri uri=data.getData();
        try {
            if (request==EXPORT) {
                try (OutputStream out=getContentResolver().openOutputStream(uri)) {
                    if (out==null) throw new IOException("No output");
                    store.exportTo(out);
                }
                toast(R.string.vault_exported);
            } else if (request==IMPORT) {
                try (InputStream in=getContentResolver().openInputStream(uri)) {
                    if (in==null) throw new IOException("No input");
                    store.importFrom(in);
                }
                VaultBiometric.clear(this);
                promptTried=true;
                render();
                toast(R.string.vault_imported);
            }
        } catch (IOException error) {
            toast(R.string.vault_invalid_file);
        }
    }

    // ------------------------------------------------------------------ biometrics

    private void biometricUnlock() {
        byte[] envelope=VaultBiometric.stored(this);
        if (envelope==null || !VaultBiometric.available(this) || store.unlocked()) return;
        try {
            Cipher cipher=VaultBiometric.unlock(envelope);
            prompt=new BiometricPrompt(this,getMainExecutor(),new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                    byte[] secretKey=null;
                    try {
                        secretKey=VaultBiometric.unwrap(VaultBiometric.authenticated(result),envelope);
                        if (store.unlockWithKey(secretKey)) { render(); resetIdle(); }
                        else { VaultBiometric.clear(VaultActivity.this); render(); }
                    } catch (Exception error) {
                        VaultCrypto.wipe(secretKey);
                        VaultBiometric.clear(VaultActivity.this);
                        render();
                    }
                }
                @Override public void onAuthenticationError(int code,CharSequence message) {}
            });
            prompt.authenticate(promptInfo(),new BiometricPrompt.CryptoObject(cipher));
        } catch (Exception error) {
            // The key was invalidated (for example a new fingerprint was enrolled): fall back to the password.
            VaultBiometric.clear(this);
            render();
        }
    }

    private BiometricPrompt.PromptInfo promptInfo() {
        return new BiometricPrompt.PromptInfo.Builder()
            .setTitle(t(R.string.vault_bio_prompt_title))
            .setNegativeButtonText(t(R.string.ui_cancel))
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build();
    }

    private void enableBiometric() {
        try {
            Cipher cipher=VaultBiometric.enroll();
            prompt=new BiometricPrompt(this,getMainExecutor(),new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                    byte[] copy=store.keyCopy();
                    try {
                        if (copy==null) return;
                        VaultBiometric.store(VaultActivity.this,VaultBiometric.wrap(VaultBiometric.authenticated(result),copy));
                        toast(R.string.vault_bio_enabled);
                    } catch (Exception error) {
                        VaultBiometric.clear(VaultActivity.this);
                        toast(R.string.vault_failed);
                    } finally { VaultCrypto.wipe(copy); }
                }
                @Override public void onAuthenticationError(int code,CharSequence message) {}
            });
            prompt.authenticate(promptInfo(),new BiometricPrompt.CryptoObject(cipher));
        } catch (Exception error) {
            VaultBiometric.clear(this);
            toast(R.string.vault_failed);
        }
    }

    // ------------------------------------------------------------------ dialogs

    private void changeMaster() {
        Dialog dialog=new Dialog(d.context);
        LinearLayout panel=ModuleUi.panel(d);
        TextView head=d.heading(t(R.string.vault_change_master),20,d.text);
        head.setPadding(dp(6),0,dp(6),dp(10));
        panel.addView(head,new LinearLayout.LayoutParams(-1,-2));
        ModuleUi.PasswordInput currentInput=secret(t(R.string.vault_current_master)), freshInput=secret(t(R.string.vault_new_master)), againInput=secret(t(R.string.vault_master_confirm));
        EditText current=currentInput.edit, fresh=freshInput.edit, again=againInput.edit;
        for (ModuleUi.PasswordInput field:new ModuleUi.PasswordInput[]{currentInput,freshInput,againInput}) {
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
            params.bottomMargin=dp(8);
            panel.addView(field.view,params);
        }
        TextView message=d.label("",14,d.danger,Design.MEDIUM);
        message.setVisibility(View.GONE);
        panel.addView(message,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout buttons=d.row();
        buttons.setGravity(Gravity.END);
        buttons.addView(d.action(t(R.string.ui_cancel),dialog::dismiss));
        buttons.addView(d.action(t(R.string.ui_done),() -> {
            if (busy) return;
            char[] old=chars(current), one=chars(fresh), two=chars(again);
            if (one.length<8) { show(message,t(R.string.vault_too_short)); }
            else if (!Arrays.equals(one,two)) { show(message,t(R.string.vault_mismatch)); }
            else {
                async(() -> store.changeMaster(old,one),(result,failure) -> {
                    VaultCrypto.wipe(old); VaultCrypto.wipe(one); VaultCrypto.wipe(two);
                    if (failure!=null) { show(message,t(R.string.vault_failed)); return; }
                    if (!Boolean.TRUE.equals(result)) { show(message,t(R.string.vault_wrong)); return; }
                    VaultBiometric.clear(this);
                    dialog.dismiss();
                    toast(R.string.vault_master_changed);
                });
                return;
            }
            VaultCrypto.wipe(old); VaultCrypto.wipe(one); VaultCrypto.wipe(two);
        }));
        panel.addView(buttons,new LinearLayout.LayoutParams(-1,-2));
        present(dialog,panel,true);
    }

    private final class Meter {
        final LinearLayout box=d.column();
        final View[] segments=new View[4];
        final TextView label;

        Meter() {
            LinearLayout bars=d.row();
            for (int i=0;i<4;i++) {
                segments[i]=new View(d.context);
                LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(5),1);
                params.setMarginEnd(i<3 ? dp(5) : 0);
                bars.addView(segments[i],params);
            }
            box.addView(bars,new LinearLayout.LayoutParams(-1,-2));
            label=d.label("",12.5f,d.muted,Design.MEDIUM);
            label.setPadding(0,dp(5),0,0);
            box.addView(label,new LinearLayout.LayoutParams(-1,-2));
            update("");
        }

        void update(String password) {
            int level=VaultCrypto.strength(password);
            int[] colors={0xffd9534f,0xffe8963a,0xffc7b52b,0xff3fa66a};
            int[] names={R.string.vault_strength_weak,R.string.vault_strength_fair,R.string.vault_strength_good,R.string.vault_strength_strong};
            for (int i=0;i<4;i++) {
                int fill=level>0 ? colors[level-1] : d.line;
                segments[i].setBackground(d.shape(i<level ? fill : d.inset,3,0));
            }
            label.setText(level==0 ? "" : t(names[level-1]));
            label.setTextColor(level==0 ? d.muted : colors[level-1]);
        }
    }

    private void editor(VaultItem existing) {
        VaultItem item=existing!=null ? existing : new VaultItem();
        Dialog dialog=new Dialog(d.context);
        LinearLayout panel=ModuleUi.panel(d);
        TextView head=d.heading(t(existing==null ? R.string.vault_add : R.string.vault_edit),20,d.text);
        head.setPadding(dp(6),0,dp(6),dp(10));
        panel.addView(head,new LinearLayout.LayoutParams(-1,-2));
        int text=InputType.TYPE_CLASS_TEXT;
        EditText title=ModuleUi.field(d,t(R.string.vault_site),item.title,text|InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        EditText user=ModuleUi.field(d,t(R.string.vault_username),item.username,text|InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        ModuleUi.PasswordInput passwordInput=ModuleUi.passwordInput(d,t(R.string.vault_password),item.password);
        EditText password=passwordInput.edit;
        EditText url=ModuleUi.field(d,t(R.string.vault_url),item.url,text|InputType.TYPE_TEXT_VARIATION_URI);
        EditText notes=ModuleUi.field(d,t(R.string.vault_notes),item.notes,text|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        notes.setMinLines(2);
        for (EditText field:new EditText[]{title,user,url,notes}) {
            field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            field.setSaveEnabled(false);
        }
        title.setSingleLine(true); user.setSingleLine(true); url.setSingleLine(true);
        panel.addView(title,spaced());
        panel.addView(user,spaced());
        LinearLayout passwordRow=d.row();
        passwordRow.addView(passwordInput.view,new LinearLayout.LayoutParams(0,-2,1));
        TextView generate=d.label(t(R.string.vault_generate),14,Color.WHITE,Design.MEDIUM);
        generate.setPadding(dp(14),dp(12),dp(14),dp(12));
        generate.setBackground(d.shape(ModuleUi.coral(),13,0));
        d.press(generate,.96f);
        LinearLayout.LayoutParams generateParams=new LinearLayout.LayoutParams(-2,-2);
        generateParams.setMarginStart(dp(8));
        passwordRow.addView(generate,generateParams);
        panel.addView(passwordRow,spaced());
        Meter meter=new Meter();
        meter.update(item.password);
        LinearLayout.LayoutParams meterParams=new LinearLayout.LayoutParams(-1,-2);
        meterParams.setMargins(dp(2),0,dp(2),dp(8));
        panel.addView(meter.box,meterParams);
        password.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) {}
            @Override public void afterTextChanged(Editable s) { meter.update(s.toString()); }
        });
        generate.setOnClickListener(v -> generator(value -> password.setText(value)));
        panel.addView(url,spaced());
        panel.addView(notes,spaced());

        final String[] chosen={existing==null ? store.firstGroup() : item.category};
        LinearLayout chipRow=d.row();
        HorizontalScrollView chipScroll=new HorizontalScrollView(d.context);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.addView(chipRow);
        Runnable[] redraw=new Runnable[1];
        redraw[0]=() -> {
            chipRow.removeAllViews();
            if (!chosen[0].isEmpty() && !store.groups.containsKey(chosen[0])) chosen[0]="";
            for (String key:new ArrayList<>(store.groups.keySet())) {
                TextView chip=ModuleUi.chip(d,categoryName(key),key.equals(chosen[0]),() -> { chosen[0]=key.equals(chosen[0]) ? "" : key; redraw[0].run(); });
                LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-2,-2);
                params.setMarginEnd(dp(8));
                chipRow.addView(chip,params);
            }
            chipRow.addView(ModuleUi.chip(d,"＋",false,() -> newGroup(id -> { chosen[0]=id; redraw[0].run(); })),new LinearLayout.LayoutParams(-2,-2));
        };
        redraw[0].run();
        panel.addView(chipScroll,new LinearLayout.LayoutParams(-1,-2));

        LinearLayout buttons=d.row();
        buttons.setPadding(0,dp(8),0,0);
        if (existing!=null) {
            TextView delete=d.action(t(R.string.ui_delete),() -> {
                dialog.dismiss();
                openDialog=ModuleUi.confirm(this,d,t(R.string.vault_delete_title),item.title,t(R.string.ui_delete),() -> {
                    store.items.remove(existing);
                    revealed.remove(existing.id);
                    saveStore();
                    refreshList();
                });
            });
            delete.setTextColor(d.danger);
            buttons.addView(delete);
        }
        View spacer=new View(d.context);
        buttons.addView(spacer,new LinearLayout.LayoutParams(0,1,1));
        buttons.addView(d.action(t(R.string.ui_cancel),dialog::dismiss));
        buttons.addView(d.action(t(R.string.ui_done),() -> {
            String name=title.getText().toString().trim(), pass=password.getText().toString();
            if (name.isEmpty() && pass.isEmpty()) { title.requestFocus(); return; }
            item.title=name; item.username=user.getText().toString().trim(); item.password=pass;
            item.url=url.getText().toString().trim(); item.notes=notes.getText().toString().trim();
            item.category=chosen[0]; item.updatedAt=System.currentTimeMillis();
            if (existing==null) store.items.add(item);
            saveStore();
            dialog.dismiss();
            refreshList();
        }));
        panel.addView(buttons,new LinearLayout.LayoutParams(-1,-2));
        present(dialog,panel,existing==null);
    }

    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
        params.bottomMargin=dp(8);
        return params;
    }

    private void saveStore() {
        try { store.save(); }
        catch (Exception error) { toast(R.string.vault_failed); }
    }

    /** Password generator. When {@code use} is null the generated password can only be copied. */
    private void generator(Consumer<String> use) {
        Dialog dialog=new Dialog(d.context);
        LinearLayout panel=ModuleUi.panel(d);
        TextView head=d.heading(t(R.string.vault_generator),20,d.text);
        head.setPadding(dp(6),0,dp(6),dp(10));
        panel.addView(head,new LinearLayout.LayoutParams(-1,-2));
        TextView preview=d.label("",19,d.text,Typeface.MONOSPACE);
        preview.setGravity(Gravity.CENTER);
        preview.setTextIsSelectable(true);
        preview.setPadding(dp(12),dp(16),dp(12),dp(16));
        preview.setBackground(d.shape(d.inset,14,0));
        panel.addView(preview,new LinearLayout.LayoutParams(-1,-2));
        Meter meter=new Meter();
        LinearLayout.LayoutParams meterParams=new LinearLayout.LayoutParams(-1,-2);
        meterParams.setMargins(dp(2),dp(10),dp(2),dp(4));
        panel.addView(meter.box,meterParams);

        TextView lengthLabel=d.label("",14,d.text,Design.MEDIUM);
        lengthLabel.setPadding(dp(2),dp(8),0,0);
        panel.addView(lengthLabel,new LinearLayout.LayoutParams(-1,-2));
        SeekBar slider=new SeekBar(d.context);
        slider.setMax(24);
        slider.setProgress(8);
        slider.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        slider.setThumbTintList(ColorStateList.valueOf(ModuleUi.coral()));
        slider.setProgressTintList(ColorStateList.valueOf(ModuleUi.coral()));
        panel.addView(slider,new LinearLayout.LayoutParams(-1,dp(40)));

        CheckBox upper=option(t(R.string.vault_upper),true), lower=option(t(R.string.vault_lower),true),
            digits=option(t(R.string.vault_numbers),true), symbols=option(t(R.string.vault_symbols),true),
            ambiguous=option(t(R.string.vault_no_ambiguous),false);
        CheckBox[] boxes={upper,lower,digits,symbols};
        for (CheckBox box:boxes) panel.addView(box,new LinearLayout.LayoutParams(-1,-2));
        panel.addView(ambiguous,new LinearLayout.LayoutParams(-1,-2));

        Runnable regenerate=() -> {
            int length=slider.getProgress()+8;
            lengthLabel.setText(t(R.string.vault_length,length));
            String value=VaultCrypto.generate(length,upper.isChecked(),lower.isChecked(),digits.isChecked(),symbols.isChecked(),ambiguous.isChecked());
            preview.setText(value);
            meter.update(value);
        };
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar,int progress,boolean fromUser) { if (fromUser) regenerate.run(); else lengthLabel.setText(t(R.string.vault_length,progress+8)); }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        for (CheckBox box:new CheckBox[]{upper,lower,digits,symbols,ambiguous}) {
            box.setOnCheckedChangeListener((button,checked) -> {
                if (!upper.isChecked() && !lower.isChecked() && !digits.isChecked() && !symbols.isChecked()) {
                    button.setChecked(true);
                    return;
                }
                regenerate.run();
            });
        }
        regenerate.run();

        LinearLayout buttons=d.row();
        buttons.setPadding(0,dp(8),0,0);
        buttons.addView(d.action(t(R.string.vault_regenerate),regenerate));
        View spacer=new View(d.context);
        buttons.addView(spacer,new LinearLayout.LayoutParams(0,1,1));
        buttons.addView(d.action(t(R.string.ui_cancel),dialog::dismiss));
        if (use!=null) buttons.addView(d.action(t(R.string.vault_use),() -> { use.accept(preview.getText().toString()); dialog.dismiss(); }));
        else buttons.addView(d.action(t(R.string.vault_copy),() -> copy(preview.getText().toString())));
        panel.addView(buttons,new LinearLayout.LayoutParams(-1,-2));
        present(dialog,panel,false);
    }

    private CheckBox option(String label,boolean checked) {
        CheckBox box=new CheckBox(d.context);
        box.setText(label);
        box.setTextColor(d.text);
        box.setTextSize(15);
        box.setChecked(checked);
        box.setButtonTintList(ColorStateList.valueOf(ModuleUi.coral()));
        box.setMinHeight(dp(44));
        return box;
    }

    // ------------------------------------------------------------------ clipboard

    private void copy(String value) {
        if (value.isEmpty()) return;
        ClipboardManager manager=(ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager==null) return;
        ClipData clip=ClipData.newPlainText("Tadwina",value);
        if (Build.VERSION.SDK_INT>=33) {
            PersistableBundle extras=new PersistableBundle();
            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true);
            clip.getDescription().setExtras(extras);
        }
        manager.setPrimaryClip(clip);
        toast(R.string.vault_copied);
        if (clipboardClear!=null) CLIP.removeCallbacks(clipboardClear);
        Context application=getApplicationContext();
        clipboardClear=() -> {
            ClipboardManager target=(ClipboardManager)application.getSystemService(Context.CLIPBOARD_SERVICE);
            if (target!=null) {
                if (Build.VERSION.SDK_INT>=28) target.clearPrimaryClip();
                else target.setPrimaryClip(ClipData.newPlainText("",""));
            }
            clipboardClear=null;
        };
        CLIP.postDelayed(clipboardClear,CLIPBOARD_MS);
    }
}
