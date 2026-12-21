package app.polya.notes;

import static app.polya.notes.AppLanguage.t;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.Configuration;
import android.graphics.Color;
import android.content.Intent;
import android.os.Build;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.Consumer;

/** Small UI toolkit shared by the Tasks and Password-manager screens. */
final class ModuleUi {
    private ModuleUi() {}

    static final class Choice {
        final String icon, label;
        final boolean danger;
        final Runnable run;
        Choice(String icon,String label,boolean danger,Runnable run) {
            this.icon=icon; this.label=label; this.danger=danger; this.run=run;
        }
    }

    /** True when the Modern layout (bottom tabs) is selected in Settings. */
    static boolean modern=true;

    static int coral() { return Color.rgb(238,111,79); }
    static int teal(Design d) { return d.dark ? Color.rgb(96,196,184) : Color.rgb(13,73,76); }
    static int banner(Design d) {
        return d.dark ? Themes.mix(d.panel,d.accent,.24f) : Themes.mix(Color.rgb(13,73,76),d.accent,.10f);
    }

    /** Builds the Design for the saved theme, exactly like the main screen does. */
    static Design design(Activity activity) {
        String theme="system";
        boolean motion=true;
        try (NotesStore store=new NotesStore(activity)) {
            theme=store.option("theme","system");
            motion=Boolean.parseBoolean(store.option("interfaceMotion","true"));
            modern=!"classic".equals(store.option("layout","modern"));
        } catch (RuntimeException ignored) {}
        boolean systemDark=(activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            ==Configuration.UI_MODE_NIGHT_YES;
        Themes.active=Themes.get(theme);
        boolean dark=Themes.active!=null ? Themes.dark(theme) : theme.equals("dark") || theme.equals("system") && systemDark;
        Design d=new Design(activity,dark,motion);
        activity.setTheme(dark ? R.style.AppTheme : R.style.LightControls);
        Window window=activity.getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Build.VERSION.SDK_INT<30 ? d.background : Color.TRANSPARENT);
        window.setStatusBarContrastEnforced(false);
        window.setNavigationBarContrastEnforced(false);
        if (Build.VERSION.SDK_INT>=30) window.setDecorFitsSystemWindows(false);
        return d;
    }

    /** Root column that respects system bars. The first child tagged with an Integer receives the top inset. */
    static LinearLayout screen(Activity activity,Design d) {
        LinearLayout root=d.column();
        root.setBackgroundColor(d.background);
        activity.setContentView(root);
        root.setOnApplyWindowInsetsListener((view,insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(),0,insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            ViewGroup group=(ViewGroup)view;
            if (group.getChildCount()>0) {
                View first=group.getChildAt(0);
                if (first.getTag() instanceof Integer) {
                    first.setPadding(first.getPaddingLeft(),(Integer)first.getTag()+insets.getSystemWindowInsetTop(),
                        first.getPaddingRight(),first.getPaddingBottom());
                }
            }
            return insets;
        });
        root.post(() -> {
            Window window=activity.getWindow();
            if (Build.VERSION.SDK_INT>=30) {
                WindowInsetsController controller=window.getInsetsController();
                if (controller!=null) {
                    controller.setSystemBarsAppearance(0,WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
                    controller.setSystemBarsAppearance(d.dark ? 0 : WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                }
            } else {
                View decor=window.getDecorView();
                int flags=decor.getSystemUiVisibility()|View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
                flags&=~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                flags=d.dark ? flags&~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : flags|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                decor.setSystemUiVisibility(flags);
            }
        });
        return root;
    }

    /** Teal banner with a back button, a title and optional trailing icon buttons. */
    static LinearLayout header(Design d,String title,Runnable back,View... trailing) {
        LinearLayout bar=d.row();
        int base=d.dp(8);
        bar.setTag(base);
        bar.setPadding(d.dp(6),base,d.dp(6),d.dp(10));
        bar.setBackground(d.shape(banner(d),0,0));
        if (back!=null) bar.addView(d.button("back",t(R.string.ui_back),Color.WHITE,back),new LinearLayout.LayoutParams(d.dp(46),d.dp(48)));
        TextView name=d.heading(title,24,Color.WHITE);
        name.setAccessibilityHeading(true);
        name.setPadding(back!=null ? d.dp(4) : d.dp(12),0,d.dp(4),0);
        bar.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        for (View view:trailing) bar.addView(view,new LinearLayout.LayoutParams(d.dp(44),d.dp(48)));
        return bar;
    }

    /**
     * Header for Tasks / Passwords. In the Modern layout these are standalone pages like Notes and Collections:
     * no back arrow, and a settings button on the trailing side.
     */
    static LinearLayout pageHeader(Activity activity,Design d,String title,View... trailing) {
        if (!modern) return header(d,title,activity::finish,trailing);
        View[] all=new View[trailing.length+1];
        System.arraycopy(trailing,0,all,0,trailing.length);
        Design.Glyph settings=d.button("settings",t(R.string.ui_settings),Color.WHITE,() -> {
            MainActivity.skipLock=true;
            activity.startActivity(new Intent(activity,MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("screen","settings"));
            activity.finish();
            activity.overridePendingTransition(0,0);
        });
        settings.scale=22;
        all[trailing.length]=settings;
        LinearLayout bar=header(d,title,null,all);
        return bar;
    }

    /** Back on a standalone page returns to Notes, like the other tabs. */
    static void backFromPage(Activity activity) {
        if (modern) go(activity,"notes",""); else activity.finish();
    }

    static TextView chip(Design d,String label,boolean selected,Runnable action) {
        TextView chip=d.label(label,14,selected ? Color.WHITE : d.text,Design.MEDIUM);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(d.dp(15),d.dp(8),d.dp(15),d.dp(8));
        chip.setBackground(d.shape(selected ? coral() : d.defaultCard(),19,selected ? 0 : d.cardBorder()));
        d.press(chip,.96f);
        chip.setOnClickListener(v -> action.run());
        return chip;
    }

    static LinearLayout iconChip(Design d,String icon,String label,boolean selected,Runnable action) {
        LinearLayout chip=d.row();
        int ink=selected ? Color.WHITE : d.text;
        chip.setPadding(d.dp(11),d.dp(7),d.dp(14),d.dp(7));
        chip.setBackground(d.shape(selected ? coral() : d.defaultCard(),19,selected ? 0 : d.cardBorder()));
        Design.Glyph glyph=new Design.Glyph(d.context,icon,ink);
        glyph.scale=16;
        chip.addView(glyph,new LinearLayout.LayoutParams(d.dp(20),d.dp(20)));
        TextView text=d.label(label,14,ink,Design.MEDIUM);
        text.setPadding(d.dp(5),0,0,0);
        chip.addView(text,new LinearLayout.LayoutParams(-2,-2));
        d.press(chip,.96f);
        chip.setOnClickListener(v -> action.run());
        return chip;
    }

    /** A masked text field with an eye button inside it that reveals or hides the text. */
    static final class PasswordInput {
        final FrameLayout view;
        final EditText edit;
        private boolean visible;
        private final View eyeShow, eyeHide;

        PasswordInput(FrameLayout view,EditText edit,View eyeShow,View eyeHide) {
            this.view=view; this.edit=edit; this.eyeShow=eyeShow; this.eyeHide=eyeHide;
        }

        void toggle() {
            visible=!visible;
            edit.setTransformationMethod(visible ? null : PasswordTransformationMethod.getInstance());
            edit.setSelection(edit.length());
            eyeShow.setVisibility(visible ? View.GONE : View.VISIBLE);
            eyeHide.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    static PasswordInput passwordInput(Design d,String hint,String value) {
        EditText edit=field(d,hint,value,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD
            |InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setSingleLine(true);
        edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        edit.setSaveEnabled(false);
        edit.setPaddingRelative(d.dp(13),d.dp(11),d.dp(50),d.dp(11));
        edit.setTransformationMethod(PasswordTransformationMethod.getInstance());
        FrameLayout box=new FrameLayout(d.context);
        box.addView(edit,new FrameLayout.LayoutParams(-1,-2));
        Design.Glyph show=new Design.Glyph(d.context,"eye",d.muted);
        Design.Glyph hide=new Design.Glyph(d.context,"eye-off",d.muted);
        show.scale=19; hide.scale=19;
        show.setContentDescription(t(R.string.vault_show));
        hide.setContentDescription(t(R.string.vault_hide));
        hide.setVisibility(View.GONE);
        for (Design.Glyph eye:new Design.Glyph[]{show,hide}) {
            FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(d.dp(44),d.dp(44),Gravity.END|Gravity.CENTER_VERTICAL);
            params.setMarginEnd(d.dp(2));
            box.addView(eye,params);
        }
        PasswordInput input=new PasswordInput(box,edit,show,hide);
        show.setOnClickListener(v -> input.toggle());
        hide.setOnClickListener(v -> input.toggle());
        return input;
    }

    static int navActive(Design d) { return d.dark ? Color.rgb(79,196,184) : Color.rgb(18,128,124); }
    static int navIdle(Design d) { return d.dark ? d.muted : Color.rgb(106,120,126); }

    /** One tab of the Modern bottom bar: grey outline icon, or solid green icon with an underline when active. */
    static View navCell(Design d,String symbol,String label,boolean active,Runnable click) {
        int ink=active ? navActive(d) : navIdle(d);
        FrameLayout cell=new FrameLayout(d.context);
        LinearLayout item=d.column();
        item.setGravity(Gravity.CENTER);
        item.setContentDescription(label);
        item.setSelected(active);
        item.setFocusable(true);
        item.setBackground(d.touch(Color.TRANSPARENT,16));
        Design.Glyph icon=new Design.Glyph(d.context,symbol,ink);
        icon.filled=active;
        icon.drawSelectedState=false;
        icon.scale=27;
        item.addView(icon,new LinearLayout.LayoutParams(d.dp(32),d.dp(28)));
        TextView text=d.label(label,12,ink,Design.MEDIUM);
        text.setMaxLines(1);
        text.setGravity(Gravity.CENTER);
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        text.setAutoSizeTextTypeUniformWithConfiguration(8,12,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams textParams=new LinearLayout.LayoutParams(-1,-2);
        textParams.topMargin=d.dp(2);
        item.addView(text,textParams);
        View line=new View(d.context);
        line.setBackground(d.shape(active ? ink : Color.TRANSPARENT,2,0));
        LinearLayout.LayoutParams under=new LinearLayout.LayoutParams(d.dp(40),d.dp(3));
        under.topMargin=d.dp(5);
        item.addView(line,under);
        d.press(item,.94f);
        item.setOnClickListener(v -> click.run());
        cell.addView(item,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        return cell;
    }

    /** The same flat bottom bar the main screen uses in the Modern layout. */
    static View bottomNav(Activity activity,Design d,String current) {
        LinearLayout bar=d.column();
        bar.setBackgroundColor(d.defaultCard());
        bar.addView(d.rule());
        LinearLayout menu=d.row();
        menu.setPadding(d.dp(6),d.dp(5),d.dp(6),d.dp(5));
        String[] keys={"notes","tasks","vault","organize"};
        String[] glyphs={"navnotes","navtasks","navvault","navcollections"};
        int[] names={R.string.ui_notes,R.string.tasks_title,R.string.vault_title,R.string.ui_collections};
        for (int i=0;i<keys.length;i++) {
            String key=keys[i];
            menu.addView(navCell(d,glyphs[i],t(names[i]),key.equals(current),() -> go(activity,key,current)),
                new LinearLayout.LayoutParams(0,d.dp(68),1));
        }
        bar.addView(menu,new LinearLayout.LayoutParams(-1,-2));
        return bar;
    }

    private static void go(Activity activity,String key,String current) {
        if (key.equals(current)) return;
        Intent intent;
        if (key.equals("tasks")) intent=new Intent(activity,TasksActivity.class);
        else if (key.equals("vault")) intent=new Intent(activity,VaultActivity.class);
        else {
            MainActivity.skipLock=true;
            intent=new Intent(activity,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("tab",key);
        }
        activity.startActivity(intent);
        activity.finish();
        activity.overridePendingTransition(0,0);
    }

    static EditText field(Design d,String hint,String value,int inputType) {
        EditText input=new EditText(d.context);
        d.tuneInput(input);
        input.setTextColor(d.text);
        input.setHintTextColor(d.muted);
        input.setTextSize(16);
        input.setTypeface(Design.SANS);
        input.setHint(hint);
        input.setInputType(inputType);
        input.setText(value);
        input.setBackground(d.shape(d.inset,13,0));
        input.setPadding(d.dp(13),d.dp(11),d.dp(13),d.dp(11));
        return input;
    }

    static LinearLayout panel(Design d) {
        LinearLayout panel=d.column();
        panel.setPadding(d.dp(16),d.dp(16),d.dp(16),d.dp(10));
        panel.setBackground(d.shape(d.panel,24,d.cardBorder()));
        return panel;
    }

    static TextView primary(Design d,String label,Runnable action) {
        TextView button=d.label(label,16,Color.WHITE,Design.MEDIUM);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(d.dp(50));
        button.setPadding(d.dp(18),d.dp(10),d.dp(18),d.dp(10));
        button.setBackground(d.shape(coral(),26,0));
        d.press(button,.97f);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    /** Presents a panel as a bottom sheet. The sheet inherits FLAG_SECURE from its activity. */
    static void show(Activity activity,Design d,Dialog dialog,View panel,boolean keyboard) {
        FrameLayout holder=new FrameLayout(d.context);
        ScrollView scroll=new ScrollView(d.context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(panel,new ScrollView.LayoutParams(-1,-2));
        holder.addView(scroll,new FrameLayout.LayoutParams(-1,-2));
        holder.setPadding(0,0,0,d.dp(12));
        dialog.setContentView(holder);
        Window window=dialog.getWindow();
        if (window!=null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setGravity(Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
            window.setDimAmount(d.dark ? .41f : .27f);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | (keyboard ? WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE : 0));
            if ((activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE)!=0)
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
        if (window!=null) window.setLayout(Math.min(activity.getResources().getDisplayMetrics().widthPixels-d.dp(26),d.dp(418)),-2);
    }

    static Dialog sheet(Activity activity,Design d,String title,Choice... rows) {
        Dialog dialog=new Dialog(d.context);
        LinearLayout panel=panel(d);
        TextView head=d.heading(title,20,d.text);
        head.setMaxLines(2);
        head.setPadding(d.dp(8),d.dp(2),d.dp(8),d.dp(8));
        panel.addView(head,new LinearLayout.LayoutParams(-1,-2));
        for (Choice choice:rows) {
            LinearLayout row=d.row();
            row.setMinimumHeight(d.dp(50));
            row.setPadding(d.dp(8),d.dp(4),d.dp(8),d.dp(4));
            row.setBackground(d.touch(Color.TRANSPARENT,12));
            int ink=choice.danger ? d.danger : d.text;
            if (!choice.icon.isEmpty()) {
                Design.Glyph glyph=new Design.Glyph(d.context,choice.icon,choice.danger ? d.danger : d.muted);
                glyph.scale=20;
                row.addView(glyph,new LinearLayout.LayoutParams(d.dp(36),d.dp(38)));
            }
            TextView text=d.label(choice.label,16,ink,Design.SANS);
            text.setPadding(d.dp(8),0,d.dp(6),0);
            row.addView(text,new LinearLayout.LayoutParams(0,-2,1));
            row.setOnClickListener(v -> { dialog.dismiss(); choice.run.run(); });
            panel.addView(row,new LinearLayout.LayoutParams(-1,-2));
        }
        show(activity,d,dialog,panel,false);
        return dialog;
    }

    static Dialog confirm(Activity activity,Design d,String title,String detail,String action,Runnable run) {
        Dialog dialog=new Dialog(d.context);
        LinearLayout panel=panel(d);
        TextView head=d.heading(title,20,d.text);
        head.setPadding(d.dp(6),0,d.dp(6),d.dp(6));
        panel.addView(head,new LinearLayout.LayoutParams(-1,-2));
        if (!detail.isEmpty()) {
            TextView body=d.label(detail,15,d.muted,Design.SANS);
            body.setLineSpacing(d.dp(3),1f);
            body.setPadding(d.dp(6),0,d.dp(6),d.dp(10));
            panel.addView(body,new LinearLayout.LayoutParams(-1,-2));
        }
        LinearLayout buttons=d.row();
        buttons.setGravity(Gravity.END);
        buttons.addView(d.action(t(R.string.ui_cancel),dialog::dismiss));
        TextView confirm=d.action(action,() -> { dialog.dismiss(); run.run(); });
        confirm.setTextColor(d.danger);
        buttons.addView(confirm);
        panel.addView(buttons,new LinearLayout.LayoutParams(-1,-2));
        show(activity,d,dialog,panel,false);
        return dialog;
    }

    static Dialog input(Activity activity,Design d,String title,String hint,String value,Consumer<String> result) {
        return input(activity,d,title,hint,value,false,result);
    }

    static Dialog input(Activity activity,Design d,String title,String hint,String value,boolean allowEmpty,Consumer<String> result) {
        Dialog dialog=new Dialog(d.context);
        LinearLayout panel=panel(d);
        TextView head=d.heading(title,20,d.text);
        head.setPadding(d.dp(6),0,d.dp(6),d.dp(10));
        panel.addView(head,new LinearLayout.LayoutParams(-1,-2));
        EditText input=field(d,hint,value,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setSelection(input.length());
        panel.addView(input,new LinearLayout.LayoutParams(-1,-2));
        Runnable done=() -> {
            String text=input.getText().toString().trim();
            if (text.isEmpty() && !allowEmpty) return;
            dialog.dismiss();
            result.accept(text);
        };
        input.setOnEditorActionListener((view,action,event) -> { done.run(); return true; });
        LinearLayout buttons=d.row();
        buttons.setGravity(Gravity.END);
        buttons.setPadding(0,d.dp(8),0,0);
        buttons.addView(d.action(t(R.string.ui_cancel),dialog::dismiss));
        buttons.addView(d.action(t(R.string.ui_done),done));
        panel.addView(buttons,new LinearLayout.LayoutParams(-1,-2));
        show(activity,d,dialog,panel,true);
        input.requestFocus();
        return dialog;
    }
}
