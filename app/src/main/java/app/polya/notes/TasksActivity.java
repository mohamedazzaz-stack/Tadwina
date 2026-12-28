package app.polya.notes;

import static app.polya.notes.AppLanguage.t;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.TimePickerDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class TasksActivity extends Activity {
    private static final int EXPORT=41, IMPORT=42, NOTIFICATIONS=43;
    private static final String PREFS="tadwina_tasks_ui", COLLAPSED="collapsed";

    private Design d;
    private TasksStore store;
    private Locale locale=Locale.getDefault();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable refreshLater=this::refresh;
    private final Set<Integer> collapsed=new HashSet<>();
    private LinearLayout list;

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(AppLanguage.localize(base)); }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        d=ModuleUi.design(this);
        locale=getResources().getConfiguration().getLocales().get(0);
        store=new TasksStore(this);
        store.load();
        if (store.rollover()) persist();
        for (String value:getSharedPreferences(PREFS,MODE_PRIVATE).getStringSet(COLLAPSED,new HashSet<>())) {
            try { collapsed.add(Integer.parseInt(value)); } catch (NumberFormatException ignored) {}
        }
        build();
    }

    @Override protected void onResume() {
        super.onResume();
        if (store!=null && list!=null) {
            store.load();
            if (store.rollover()) persist();
            refresh();
        }
    }

    @Override public void onBackPressed() { ModuleUi.backFromPage(this); }

    @Override protected void onDestroy() {
        handler.removeCallbacks(refreshLater);
        super.onDestroy();
    }

    private int dp(float value) { return d.dp(value); }

    private void persist() {
        try { store.save(); }
        catch (IOException error) { Toast.makeText(this,t(R.string.tasks_failed),Toast.LENGTH_SHORT).show(); }
    }

    private void build() {
        LinearLayout root=ModuleUi.screen(this,d);
        Design.Glyph more=d.button("more",t(R.string.ui_note_actions),Color.WHITE,this::topMenu);
        more.scale=22;
        root.addView(ModuleUi.pageHeader(this,d,t(R.string.tasks_title),more),new LinearLayout.LayoutParams(-1,-2));

        FrameLayout stage=new FrameLayout(d.context);
        ScrollView scroll=new ScrollView(d.context);
        scroll.setVerticalScrollBarEnabled(false);
        list=d.column();
        list.setPadding(dp(12),dp(8),dp(12),dp(96));
        scroll.addView(list,new ScrollView.LayoutParams(-1,-2));
        stage.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        Design.Glyph plus=d.button("plus",t(R.string.tasks_add),Color.WHITE,() -> form(null));
        plus.scale=28;
        plus.setBackground(d.shape(ModuleUi.coral(),29,0));
        plus.setElevation(dp(5));
        FrameLayout.LayoutParams plusParams=new FrameLayout.LayoutParams(dp(58),dp(58),Gravity.BOTTOM|Gravity.END);
        plusParams.setMargins(dp(16),dp(16),dp(18),dp(18));
        stage.addView(plus,plusParams);
        root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        if (ModuleUi.modern) root.addView(ModuleUi.bottomNav(this,d,"tasks"),new LinearLayout.LayoutParams(-1,-2));
        refresh();
        root.requestApplyInsets();
    }

    // ------------------------------------------------------------------ sections

    private void refresh() {
        list.removeAllViews();
        String today=TasksStore.today();
        List<List<TaskItem>> groups=new ArrayList<>();
        for (int i=0;i<4;i++) groups.add(new ArrayList<>());
        for (TaskItem item:store.items) {
            groups.get(TasksStore.section(item,today)).add(item);
            // A repeating task keeps its coming days: it stays in Upcoming even after today's turn is done.
            if (TaskItem.EVERYDAY.equals(item.scheduleType)) groups.get(TasksStore.UPCOMING_SECTION).add(item);
        }
        groups.get(TasksStore.TODAY_SECTION).sort((first,second) -> {
            if (first.priority!=second.priority) return Integer.compare(second.priority,first.priority);
            boolean firstTime=!first.dueTime.isEmpty(), secondTime=!second.dueTime.isEmpty();
            if (firstTime!=secondTime) return firstTime ? -1 : 1;
            int byTime=first.dueTime.compareTo(second.dueTime);
            return byTime!=0 ? byTime : Long.compare(second.createdAt,first.createdAt);
        });
        groups.get(TasksStore.UPCOMING_SECTION).sort((first,second) -> {
            int byDate=upcomingDate(first).compareTo(upcomingDate(second));
            if (byDate!=0) return byDate;
            int byTime=first.dueTime.compareTo(second.dueTime);
            return byTime!=0 ? byTime : Long.compare(second.createdAt,first.createdAt);
        });
        groups.get(TasksStore.DONE_SECTION).sort((first,second) -> {
            int byDay=second.lastCompletedDate.compareTo(first.lastCompletedDate);
            return byDay!=0 ? byDay : Long.compare(second.createdAt,first.createdAt);
        });
        groups.get(TasksStore.UNFINISHED_SECTION).sort((first,second) -> {
            int byDate=first.targetDate.compareTo(second.targetDate);
            return byDate!=0 ? byDate : Long.compare(second.createdAt,first.createdAt);
        });
        int[] titles={R.string.tasks_today,R.string.tasks_upcoming,R.string.tasks_completed,R.string.tasks_unfinished};
        // Today first, then what was missed, then what is coming, and finally what is done.
        int[] order={TasksStore.TODAY_SECTION,TasksStore.UNFINISHED_SECTION,TasksStore.UPCOMING_SECTION,TasksStore.DONE_SECTION};
        for (int section:order) {
            if (section==TasksStore.UNFINISHED_SECTION && groups.get(section).isEmpty()) continue;
            addSection(section,t(titles[section]),groups.get(section));
        }
    }

    private void addSection(int section,String title,List<TaskItem> items) {
        boolean closed=collapsed.contains(section);
        LinearLayout header=d.row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(6),dp(12),dp(2),dp(4));
        TextView name=d.heading(title,22,d.dark ? d.text : ModuleUi.banner(d));
        name.setTypeface(Design.DISPLAY,android.graphics.Typeface.BOLD);
        name.setAccessibilityHeading(true);
        header.addView(name,new LinearLayout.LayoutParams(-2,-2));
        TextView count=d.label(Integer.toString(items.size()),13,Color.WHITE,Design.MEDIUM);
        count.setGravity(Gravity.CENTER);
        count.setMinWidth(dp(24));
        count.setPadding(dp(8),dp(2),dp(8),dp(2));
        count.setBackground(d.shape(section==TasksStore.DONE_SECTION ? d.muted : ModuleUi.coral(),12,0));
        LinearLayout.LayoutParams countParams=new LinearLayout.LayoutParams(-2,-2);
        countParams.setMarginStart(dp(10));
        header.addView(count,countParams);
        header.addView(new View(d.context),new LinearLayout.LayoutParams(0,1,1));
        Design.Glyph chevron=new Design.Glyph(d.context,"down",d.muted);
        chevron.scale=22;
        chevron.setRotation(closed ? -90f : 0f);
        header.addView(chevron,new LinearLayout.LayoutParams(dp(40),dp(40)));
        header.setContentDescription(title);
        d.press(header,.99f);
        LinearLayout body=d.column();
        body.setVisibility(closed ? View.GONE : View.VISIBLE);
        header.setOnClickListener(v -> {
            boolean nowClosed=!collapsed.contains(section);
            if (nowClosed) collapsed.add(section); else collapsed.remove(Integer.valueOf(section));
            Set<String> saved=new HashSet<>();
            for (Integer value:collapsed) saved.add(Integer.toString(value));
            getSharedPreferences(PREFS,MODE_PRIVATE).edit().putStringSet(COLLAPSED,saved).apply();
            chevron.animate().rotation(nowClosed ? -90f : 0f).setDuration(160).start();
            body.setVisibility(nowClosed ? View.GONE : View.VISIBLE);
        });
        list.addView(header,new LinearLayout.LayoutParams(-1,-2));
        if (items.isEmpty()) {
            TextView empty=d.label(t(R.string.tasks_empty),14,d.muted,Design.SANS);
            empty.setPadding(dp(8),dp(4),dp(8),dp(8));
            body.addView(empty,new LinearLayout.LayoutParams(-1,-2));
        }
        for (TaskItem item:items) {
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
            params.setMargins(0,dp(3),0,dp(4));
            body.addView(card(item,section),params);
        }
        list.addView(body,new LinearLayout.LayoutParams(-1,-2));
    }

    /** Date shown for an upcoming entry: the next occurrence for repeating tasks. */
    private static String upcomingDate(TaskItem task) {
        return TaskItem.EVERYDAY.equals(task.scheduleType) ? TasksStore.tomorrow() : task.targetDate;
    }

    private View card(TaskItem task,int section) {
        boolean occurrence=section==TasksStore.UPCOMING_SECTION && TaskItem.EVERYDAY.equals(task.scheduleType);
        LinearLayout row=d.row();
        row.setPadding(dp(13),dp(11),dp(4),dp(11));
        boolean important=task.priority==TaskItem.HIGH && !task.isCompleted;
        row.setBackground(d.cardBox(d.defaultCard(),16,important ? ModuleUi.coral() : d.cardBorder()));
        row.setAlpha(task.isCompleted && !occurrence ? .62f : 1f);
        Check check=new Check(d.context,ModuleUi.teal(d),ModuleUi.coral());
        check.set(task.isCompleted && !occurrence,false);
        row.addView(check,new LinearLayout.LayoutParams(dp(28),dp(28)));

        LinearLayout text=d.column();
        text.setPadding(dp(12),0,dp(6),0);
        boolean struck=task.isCompleted && !occurrence;
        TextView title=d.label(task.title,16,struck ? d.muted : d.text,Design.MEDIUM);
        title.setLineSpacing(dp(2),1f);
        if (struck) title.setPaintFlags(title.getPaintFlags()|Paint.STRIKE_THRU_TEXT_FLAG);
        text.addView(title,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout badges=d.row();
        boolean any=false;
        if (section==TasksStore.UNFINISHED_SECTION && !task.targetDate.isEmpty()) {
            badges.addView(badge("calendar",shortDate(task.targetDate),d.danger),badgeParams());
            any=true;
        }
        if (section==TasksStore.UPCOMING_SECTION && !upcomingDate(task).isEmpty()) {
            badges.addView(badge("calendar",shortDate(upcomingDate(task)),ModuleUi.coral()),badgeParams());
            any=true;
        }
        if (!task.dueTime.isEmpty()) {
            badges.addView(badge(task.reminder ? "bell" : "clock",shortTime(task.dueTime),ModuleUi.teal(d)),badgeParams());
            any=true;
        }
        if (TaskItem.EVERYDAY.equals(task.scheduleType)) { badges.addView(badge("repeat",t(R.string.tasks_everyday),ModuleUi.teal(d)),badgeParams()); any=true; }
        if (task.priority==TaskItem.HIGH) { badges.addView(badge("star",t(R.string.tasks_important),ModuleUi.coral()),badgeParams()); any=true; }
        if (any) {
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
            params.topMargin=dp(7);
            text.addView(badges,params);
        }
        row.addView(text,new LinearLayout.LayoutParams(0,-2,1));
        Design.Glyph more=d.button("more",t(R.string.ui_note_actions),d.muted,() -> menu(task));
        more.scale=18;
        row.addView(more,new LinearLayout.LayoutParams(dp(42),dp(44)));
        // A future occurrence of a repeating task cannot be ticked today; tapping it opens the task menu instead.
        row.setOnClickListener(v -> { if (occurrence) menu(task); else toggle(task,check); });
        return row;
    }

    private LinearLayout.LayoutParams badgeParams() {
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-2,-2);
        params.setMarginEnd(dp(6));
        return params;
    }

    private View badge(String icon,String label,int color) {
        LinearLayout pill=d.row();
        pill.setPadding(dp(7),dp(3),dp(10),dp(3));
        pill.setBackground(d.shape(Themes.mix(d.defaultCard(),color,.16f),12,0));
        Design.Glyph glyph=new Design.Glyph(d.context,icon,color);
        glyph.scale=13;
        pill.addView(glyph,new LinearLayout.LayoutParams(dp(16),dp(16)));
        TextView text=d.label(label,12,color,Design.MEDIUM);
        text.setPadding(dp(3),0,0,0);
        pill.addView(text,new LinearLayout.LayoutParams(-2,-2));
        return pill;
    }

    private String shortDate(String iso) {
        try { return LocalDate.parse(iso).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)); }
        catch (RuntimeException invalid) { return iso; }
    }

    private String shortTime(String hhmm) {
        try { return LocalTime.parse(hhmm).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)); }
        catch (RuntimeException invalid) { return hhmm; }
    }

    private void toggle(TaskItem task,Check check) {
        task.isCompleted=!task.isCompleted;
        task.lastCompletedDate=task.isCompleted ? TasksStore.today() : "";
        persist();
        TaskReminders.schedule(this,task);
        if (task.isCompleted) TaskReminders.cancelNotification(this,task.id);
        check.set(task.isCompleted,true);
        handler.removeCallbacks(refreshLater);
        handler.postDelayed(refreshLater,260);
    }

    private void menu(TaskItem task) {
        ArrayList<ModuleUi.Choice> rows=new ArrayList<>();
        rows.add(new ModuleUi.Choice("edit",t(R.string.tasks_edit),false,() -> form(task)));
        rows.add(new ModuleUi.Choice("star",t(task.priority==TaskItem.HIGH ? R.string.tasks_priority_normal : R.string.tasks_priority_high),false,() -> {
            task.priority=task.priority==TaskItem.HIGH ? TaskItem.NORMAL : TaskItem.HIGH;
            persist(); refresh();
        }));
        rows.add(new ModuleUi.Choice("trash",t(R.string.tasks_delete),true,() ->
            ModuleUi.confirm(this,d,t(R.string.tasks_delete),task.title,t(R.string.ui_delete),() -> {
                store.items.remove(task);
                TaskReminders.cancel(this,task.id);
                persist(); refresh();
            })));
        ModuleUi.sheet(this,d,task.title,rows.toArray(new ModuleUi.Choice[0]));
    }

    // ------------------------------------------------------------------ add / edit form

    private LinearLayout pickerRow(String icon,int color) {
        LinearLayout row=d.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12),dp(10),dp(12),dp(10));
        row.setBackground(d.shape(d.inset,13,0));
        Design.Glyph glyph=new Design.Glyph(d.context,icon,color);
        glyph.scale=19;
        row.addView(glyph,new LinearLayout.LayoutParams(dp(26),dp(26)));
        TextView text=d.label("",16,d.text,Design.MEDIUM);
        text.setPadding(dp(10),0,0,0);
        row.addView(text,new LinearLayout.LayoutParams(0,-2,1));
        d.press(row,.98f);
        return row;
    }

    private static void setRow(LinearLayout row,String value) { ((TextView)row.getChildAt(1)).setText(value); }

    private LinearLayout labelled(String label,View content,View trailing) {
        LinearLayout box=d.column();
        TextView name=d.label(label,13,d.muted,Design.MEDIUM);
        name.setPadding(dp(3),dp(10),0,dp(4));
        box.addView(name,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout line=d.row();
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.addView(content,new LinearLayout.LayoutParams(0,-2,1));
        if (trailing!=null) line.addView(trailing,new LinearLayout.LayoutParams(dp(44),dp(44)));
        box.addView(line,new LinearLayout.LayoutParams(-1,-2));
        return box;
    }

    private Switch toggleSwitch(boolean on) {
        Switch control=new Switch(d.context);
        control.setChecked(on);
        control.setThumbTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},new int[]{ModuleUi.coral(),d.muted}));
        control.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},
            new int[]{Themes.mix(d.panel,ModuleUi.coral(),.45f),d.line}));
        return control;
    }

    private LinearLayout switchRow(String label,Switch control) {
        LinearLayout row=d.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(3),dp(6),0,dp(2));
        row.addView(d.label(label,16,d.text,Design.MEDIUM),new LinearLayout.LayoutParams(0,-2,1));
        row.addView(control,new LinearLayout.LayoutParams(-2,-2));
        return row;
    }

    private void form(TaskItem existing) {
        TaskItem task=existing!=null ? existing : new TaskItem();
        Dialog dialog=new Dialog(d.context);
        LinearLayout panel=ModuleUi.panel(d);
        TextView head=d.heading(t(existing==null ? R.string.tasks_add : R.string.tasks_edit),20,d.text);
        head.setPadding(dp(6),0,dp(6),dp(6));
        panel.addView(head,new LinearLayout.LayoutParams(-1,-2));
        EditText title=ModuleUi.field(d,t(R.string.tasks_hint),task.title,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        title.setSingleLine(true);
        title.setImeOptions(EditorInfo.IME_ACTION_DONE);
        panel.addView(title,new LinearLayout.LayoutParams(-1,-2));

        // State edited by the pickers
        final String[] date={existing==null ? TasksStore.today() : task.targetDate};
        final String[] time={task.dueTime};
        final boolean[] repeat={TaskItem.EVERYDAY.equals(task.scheduleType)};
        final boolean[] remind={task.reminder};

        LinearLayout dateRow=pickerRow("calendar",ModuleUi.coral());
        LinearLayout timeRow=pickerRow("clock",ModuleUi.teal(d));
        LinearLayout dayChips=d.row();
        HorizontalScrollView dayScroll=new HorizontalScrollView(d.context);
        dayScroll.setHorizontalScrollBarEnabled(false);
        dayScroll.addView(dayChips);
        Switch repeatSwitch=toggleSwitch(repeat[0]);
        Switch remindSwitch=toggleSwitch(remind[0]);

        Runnable[] redraw=new Runnable[1];
        redraw[0]=() -> {
            setRow(dateRow,date[0].isEmpty() ? t(R.string.tasks_no_date) : fullDate(date[0]));
            setRow(timeRow,time[0].isEmpty() ? t(R.string.tasks_no_time) : shortTime(time[0]));
            dayChips.removeAllViews();
            DayOfWeek selected=null;
            try { if (!date[0].isEmpty()) selected=LocalDate.parse(date[0]).getDayOfWeek(); } catch (RuntimeException ignored) {}
            for (DayOfWeek day:DayOfWeek.values()) {
                TextView chip=ModuleUi.chip(d,day.getDisplayName(TextStyle.SHORT,locale),day==selected,() -> {
                    date[0]=nextDate(day).toString();
                    repeat[0]=false;
                    repeatSwitch.setChecked(false);
                    redraw[0].run();
                });
                LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-2,-2);
                params.setMarginEnd(dp(7));
                dayChips.addView(chip,params);
            }
        };

        dateRow.setOnClickListener(v -> {
            LocalDate base=today(date[0]);
            DatePickerDialog picker=new DatePickerDialog(this,(view,year,month,day) -> {
                date[0]=LocalDate.of(year,month+1,day).toString();
                redraw[0].run();
            },base.getYear(),base.getMonthValue()-1,base.getDayOfMonth());
            picker.show();
        });
        Design.Glyph clearDate=d.button("close",t(R.string.tasks_no_date),d.muted,() -> { date[0]=""; redraw[0].run(); });
        clearDate.scale=17;
        panel.addView(labelled(t(R.string.tasks_date),dateRow,clearDate),new LinearLayout.LayoutParams(-1,-2));
        panel.addView(labelled(t(R.string.tasks_day),dayScroll,null),new LinearLayout.LayoutParams(-1,-2));

        Runnable pickTime=() -> {
            LocalTime base=time[0].isEmpty() ? LocalTime.of(9,0) : LocalTime.parse(time[0]);
            new TimePickerDialog(this,(view,hour,minute) -> {
                time[0]=String.format(Locale.ROOT,"%02d:%02d",hour,minute);
                redraw[0].run();
            },base.getHour(),base.getMinute(),DateFormat.is24HourFormat(this)).show();
        };
        timeRow.setOnClickListener(v -> pickTime.run());
        Design.Glyph clearTime=d.button("close",t(R.string.tasks_no_time),d.muted,() -> {
            time[0]="";
            remind[0]=false;
            remindSwitch.setChecked(false);
            redraw[0].run();
        });
        clearTime.scale=17;
        panel.addView(labelled(t(R.string.tasks_time),timeRow,clearTime),new LinearLayout.LayoutParams(-1,-2));

        panel.addView(switchRow(t(R.string.tasks_repeat_daily),repeatSwitch),new LinearLayout.LayoutParams(-1,-2));
        repeatSwitch.setOnCheckedChangeListener((button,on) -> repeat[0]=on);
        panel.addView(switchRow(t(R.string.tasks_reminder),remindSwitch),new LinearLayout.LayoutParams(-1,-2));
        remindSwitch.setOnCheckedChangeListener((button,on) -> {
            remind[0]=on;
            if (!on) return;
            if (Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    !=android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},NOTIFICATIONS);
            if (time[0].isEmpty()) pickTime.run();
        });
        redraw[0].run();

        Runnable save=() -> {
            String text=title.getText().toString().trim();
            if (text.isEmpty()) { title.requestFocus(); return; }
            task.title=text;
            task.targetDate=date[0];
            task.dueTime=time[0];
            task.reminder=remind[0] && !time[0].isEmpty();
            String today=TasksStore.today(), tomorrow=TasksStore.tomorrow();
            if (repeat[0]) task.scheduleType=TaskItem.EVERYDAY;
            else if (date[0].isEmpty()) task.scheduleType=TaskItem.NONE;
            else if (date[0].compareTo(today)<=0) task.scheduleType=TaskItem.TODAY;
            else if (date[0].equals(tomorrow)) task.scheduleType=TaskItem.TOMORROW;
            else task.scheduleType=TaskItem.DATE;
            if (existing==null) store.items.add(0,task);
            persist();
            TaskReminders.schedule(this,task);
            dialog.dismiss();
            refresh();
        };
        title.setOnEditorActionListener((view,action,event) -> { save.run(); return true; });
        LinearLayout buttons=d.row();
        buttons.setGravity(Gravity.END);
        buttons.setPadding(0,dp(12),0,0);
        buttons.addView(d.action(t(R.string.ui_cancel),dialog::dismiss));
        buttons.addView(d.action(t(R.string.ui_done),save));
        panel.addView(buttons,new LinearLayout.LayoutParams(-1,-2));
        ModuleUi.show(this,d,dialog,panel,existing==null);
    }

    private LocalDate today(String iso) {
        try { return iso.isEmpty() ? LocalDate.now() : LocalDate.parse(iso); }
        catch (RuntimeException invalid) { return LocalDate.now(); }
    }

    private String fullDate(String iso) {
        try {
            LocalDate date=LocalDate.parse(iso);
            return date.getDayOfWeek().getDisplayName(TextStyle.FULL,locale)+", "
                +date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale));
        } catch (RuntimeException invalid) { return iso; }
    }

    /** Today if it is that weekday, otherwise the next one. */
    private static LocalDate nextDate(DayOfWeek day) {
        LocalDate date=LocalDate.now();
        while (date.getDayOfWeek()!=day) date=date.plusDays(1);
        return date;
    }

    // ------------------------------------------------------------------ import / export

    private void topMenu() {
        ModuleUi.sheet(this,d,t(R.string.tasks_title),
            new ModuleUi.Choice("download",t(R.string.tasks_export),false,() -> {
                Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE,"tadwina-tasks.json");
                startActivityForResult(intent,EXPORT);
            }),
            new ModuleUi.Choice("share",t(R.string.tasks_import),false,() -> {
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
                Toast.makeText(this,t(R.string.tasks_exported),Toast.LENGTH_SHORT).show();
            } else if (request==IMPORT) {
                try (InputStream in=getContentResolver().openInputStream(uri)) {
                    if (in==null) throw new IOException("No input");
                    store.importFrom(in);
                }
                for (TaskItem task:store.items) TaskReminders.schedule(this,task);
                refresh();
                Toast.makeText(this,t(R.string.tasks_imported),Toast.LENGTH_SHORT).show();
            }
        } catch (IOException|org.json.JSONException error) {
            Toast.makeText(this,t(R.string.tasks_failed),Toast.LENGTH_SHORT).show();
        }
    }

    /** Round checkbox with a short animated tick. */
    private static final class Check extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tick=new Path();
        private final int ring, fill;
        private float progress;
        private ValueAnimator animator;

        Check(Context context,int ring,int fill) {
            super(context);
            this.ring=ring; this.fill=fill;
            setClickable(false);
        }

        void set(boolean checked,boolean animate) {
            if (animator!=null) animator.cancel();
            float target=checked ? 1f : 0f;
            if (!animate) { progress=target; invalidate(); return; }
            animator=ValueAnimator.ofFloat(progress,target);
            animator.setDuration(200);
            animator.addUpdateListener(animation -> { progress=(Float)animation.getAnimatedValue(); invalidate(); });
            animator.start();
        }

        @Override protected void onDraw(Canvas canvas) {
            float size=Math.min(getWidth(),getHeight());
            float density=getResources().getDisplayMetrics().density;
            float cx=getWidth()/2f, cy=getHeight()/2f, radius=size/2f-2f*density;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(fill);
            paint.setAlpha(Math.round(255*progress));
            canvas.drawCircle(cx,cy,radius*(.55f+.45f*progress),paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f*density);
            paint.setColor(progress>0.5f ? fill : ring);
            canvas.drawCircle(cx,cy,radius,paint);
            if (progress>0f) {
                tick.reset();
                tick.moveTo(cx-radius*.42f,cy+radius*.02f);
                tick.lineTo(cx-radius*.1f,cy+radius*.34f);
                tick.lineTo(cx+radius*.46f,cy-radius*.3f);
                paint.setColor(Color.WHITE);
                paint.setAlpha(Math.round(255*progress));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setStrokeWidth(2.4f*density);
                canvas.drawPath(tick,paint);
            }
        }
    }
}
