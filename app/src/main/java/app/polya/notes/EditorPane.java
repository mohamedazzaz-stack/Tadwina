package app.polya.notes;

import static app.polya.notes.AppLanguage.t;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import android.text.*;
import android.text.style.BackgroundColorSpan;
import android.text.style.CharacterStyle;
import android.text.style.UpdateAppearance;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.widget.*;
import org.json.JSONArray;
import java.io.File;
import java.util.*;
import java.util.regex.*;

final class EditorPane extends LinearLayout {
    private static final Pattern MARKDOWN_PREFIX = Pattern.compile("^([-*]|>|- \\[ \\]|- \\[x\\]|[0-9]+\\.) $");
    private static final Pattern HASHTAG = Pattern.compile("(?:^|\\s)#([\\p{L}\\p{N}_/-]*)$");
    private static final Pattern NUMBERED=Pattern.compile("^([0-9]{1,9})\\. ");
    private static final Pattern MARKDOWN_INLINE=Pattern.compile(
        "(?<![\\\\*_~`])(\\*{1,3}|_{1,3}|~~|`)(?![\\s*_~`])([^\\n]+?)(?<![\\s*_~`])\\1$");
    final MainActivity host;
    final Design d;
    final NotesStore.Note note;
    final boolean readOnly;
    /** Reading mode: the note is shown for reading only and the bottom toolbar is hidden. */
    boolean reading;
    /** True while the note is edited as raw Markdown instead of rich text. */
    boolean markdownMode;
    private Design.Glyph readButton, writeButton;
    private android.text.InputFilter[] bodyFilters=new android.text.InputFilter[0], titleFilters=new android.text.InputFilter[0];
    final EditText title;
    final EditText body;
    final ScrollView scroll;
    private final LinearLayout assets, tagLine, formatting, suggestions;
    private final TextView date;
    private FrameLayout findPanel;
    private final FrameLayout findViewport;
    private EditText findInput;
    private GlassBackdrop findBackdrop;
    private TextView findCount;
    private View findPrevious, findNext;
    private Pattern findPattern;
    private int activeHit;
    private final ArrayList<SearchHit> hits=new ArrayList<>();
    private final Runnable refreshFind=this::refreshFind;
    private GlassBackdrop toolbarBackdrop;
    private final LinearLayout editorControls;
    private Design.Glyph textTool, checkTool, listTool;
    private int barTeal, barCoral;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Deque<Draft> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private final Map<String, Boolean> typing = new LinkedHashMap<>();
    private String pendingBlock;
    private int headingLine=-1;
    private int pendingHeadingEdit=-1;
    private final Runnable formatHeading=this::formatPendingHeading;
    private boolean internal, keyboard;
    private int editStart, editCount;
    private long lastHistory;
    private final Runnable save = this::flush;

    private static final class Draft {
        final String title, body;
        final JSONArray styles;
        final int start, end;
        Draft(String title, String body, JSONArray styles, int start, int end) {
            this.title = title; this.body = body; this.styles = styles; this.start = start; this.end = end;
        }
    }

    private static final class SearchHit {
        final EditText field;
        final int start, end;
        BackgroundColorSpan span;
        SearchHit(EditText field,int start,int end) { this.field=field; this.start=start; this.end=end; }
    }

    EditorPane(MainActivity activity, NotesStore.Note note,String find) {
        super(activity);
        host = activity; this.note = note; d = activity.d; readOnly = note.state == NotesStore.TRASH;
        setOrientation(VERTICAL);
        setBackgroundColor(d.editorColor(note));
        setFocusableInTouchMode(true);

        LinearLayout header = d.row();
        header.setPadding(d.dp(10), d.dp(5), d.dp(10), d.dp(5));
        header.addView(d.button("back", t(R.string.ui_back_to_notes), d.text, host::closeEditor));
        date = d.label("", 12.5f, d.muted, Design.MEDIUM);
        date.setGravity(Gravity.CENTER);
        header.addView(date, new LayoutParams(0, -2, 1f));
        readButton=d.button("eye",t(R.string.ui_reading_mode),d.text,() -> setReading(true));
        writeButton=d.button("edit",t(R.string.ui_writing_mode),ModuleUi.coral(),() -> setReading(false));
        writeButton.setVisibility(View.GONE);
        if (!readOnly) { header.addView(readButton); header.addView(writeButton); }
        header.addView(d.button("search",t(R.string.ui_find_in_note),d.text,() -> buildFindPanel("",true)));
        header.addView(d.button("copy", t(R.string.ui_copy_all), d.text, () -> { flush(); host.copyNote(note); }));
        header.addView(d.button("more", t(R.string.ui_note_actions), d.text, () -> { flush(); host.noteActions(note); }));
        addView(header, new LayoutParams(-1, -2));
        addView(d.rule());

        scroll = new ScrollView(host);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        FrameLayout workspace = new FrameLayout(host);
        FrameLayout pageViewport=new FrameLayout(host);
        findViewport=pageViewport;
        pageViewport.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        workspace.addView(pageViewport,new FrameLayout.LayoutParams(-1,-1));
        addView(workspace, new LayoutParams(-1, 0, 1f));
        LinearLayout page = d.column();
        page.setPadding(d.dp(24), d.dp(28), d.dp(24), d.dp(36));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        page.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            int side = Math.max(d.dp(24), (scroll.getWidth()-d.dp(720))/2);
            if (page.getPaddingLeft() != side) page.setPadding(side, d.dp(28), side, d.dp(36));
        });

        tagLine = d.row();
        page.addView(tagLine, new LayoutParams(-1, -2));
        title = field(new EditorInput(d.context), 34, Design.DISPLAY, t(R.string.ui_title), t(R.string.ui_note_title));
        title.setLetterSpacing(-.033f);
        title.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES |
            android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        title.setTypeface(Design.DISPLAY);
        title.setLineSpacing(d.dp(2), 1);
        title.setText(note.title);
        title.setFilters(new InputFilter[]{(source,start,end,dest,dstart,dend) ->
            internal ? null : titleFilter(source,start,end,dest,dstart,dend)});
        page.addView(title, new LayoutParams(-1, -2));

        body = new BodyEdit(d.context);
        if (Design.userFont!=null) body.setTypeface(Design.userFont);
        body.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE |
            android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        field(body, host.editorSize(), Design.SANS, t(R.string.ui_start_writing), t(R.string.ui_note_text));
        body.setHighlightColor(d.dark ? 0xff43474e : 0xffd8dfe7);
        body.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_ENTER_ACTION);
        body.setLineSpacing(d.dp(4), 1.16f);
        body.setMinHeight(d.dp(148));
        body.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_HIGH_QUALITY);
        markdownMode=note.markdown;
        body.setText(markdownMode ? MarkdownHighlight.highlight(note.body,d) : RichText.decode(note.body, note.styles, d));
        body.setSelection(Math.max(0, Math.min(note.cursor, body.length())));
        LayoutParams bodyParams = new LayoutParams(-1, -2); bodyParams.topMargin = d.dp(15);
        page.addView(body, bodyParams);

        assets = d.column();
        page.addView(assets, new LayoutParams(-1, -2));
        refreshAssets();
        refreshDetails();

        suggestions = d.row();
        suggestions.setPadding(d.dp(16),0,d.dp(16),0);
        suggestions.setVisibility(GONE);
        editorControls=d.column();
        LinearLayout controls=editorControls;
        controls.addView(suggestions,new LayoutParams(-1,-2));
        formatting = d.row();
        formatting.setPadding(d.dp(3), d.dp(2), d.dp(3), d.dp(2));
        HorizontalScrollView ribbon = new HorizontalScrollView(host);
        ribbon.setHorizontalScrollBarEnabled(false);
        ribbon.setFillViewport(true);
        FrameLayout toolbar=new FrameLayout(host);
        toolbarBackdrop=d.floatingSurface(toolbar,pageViewport,d.paper,28,false);
        // Cream pill with teal icons and coral accent dots.
        barTeal=d.dark ? android.graphics.Color.rgb(96,196,184) : android.graphics.Color.rgb(13,73,76);
        barCoral=android.graphics.Color.rgb(238,111,79);
        if (toolbar.getChildCount()>0) toolbar.getChildAt(0).setBackground(d.shape(
            d.dark ? Themes.mix(d.panel,d.accent,.06f) : Themes.mix(d.panel,d.accent,.14f),28,0));
        scroll.setOnScrollChangeListener((view,x,y,oldX,oldY) -> refreshGlass());
        ribbon.addView(formatting);
        toolbar.addView(ribbon,new FrameLayout.LayoutParams(-1,-1));

        textTool=addTool("text", t(R.string.ui_text_formatting), this::formats);
        checkTool=addTool("box", t(R.string.ui_checklist), () -> lineStyle(RichText.OPEN));
        listTool=addTool("list", t(R.string.ui_list_options), this::blocks);
        addTool("clip", t(R.string.ui_add_attachment), host::attachmentActions);
        View separator = new View(host);
        separator.setBackgroundColor(barCoral);
        separator.setAlpha(.55f);
        LayoutParams sep = new LayoutParams(d.dp(1.5f), d.dp(26)); sep.setMargins(d.dp(4),0,d.dp(4),0);
        formatting.addView(separator, sep);
        addTool("undo", t(R.string.ui_undo_edit), () -> travel(undo,redo));
        addTool("redo", t(R.string.ui_redo_edit), () -> travel(redo,undo));
        LayoutParams tools = new LayoutParams(-1,d.dp(58)); tools.setMargins(d.dp(14),d.dp(6),d.dp(14),d.dp(10));
        tools.gravity=Gravity.CENTER_HORIZONTAL;
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (b-t!=ob-ot) keepCaretVisible();
        });
        if (!readOnly) {
            controls.addView(toolbar, tools);
            workspace.addView(controls,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
            controls.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
                int width=Math.min(r-l-d.dp(28),d.dp(410));
                if (width>0 && tools.width!=width) {
                    tools.width=width;
                    toolbar.setLayoutParams(tools);
                }
                int reserved=b-t;
                if (scroll.getPaddingBottom()!=reserved) scroll.setPadding(0,0,0,reserved);
                keepCaretVisible();
                refreshGlass();
            });
            refreshTools();
        }

        if (readOnly) {
            for (EditText field : new EditText[]{title,body}) {
                field.setTextIsSelectable(true);
                field.setKeyListener(null);
            }
            TextView restore = d.action(t(R.string.ui_restore_note), () -> host.restore(Collections.singletonList(note)));
            addView(restore, new LayoutParams(-1,-2));
        } else {
            title.addTextChangedListener(watcher(false));
            body.addTextChangedListener(watcher(true));
        }
        if (note.protectedNote()) {
            setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            for (EditText input:new EditText[]{title,body}) {
                input.setSaveEnabled(false);
                input.setImeOptions(input.getImeOptions() | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
                input.setTextClassifier(android.view.textclassifier.TextClassifier.NO_OP);
                ActionMode.Callback privateActions=new ActionMode.Callback() {
                    @Override public boolean onCreateActionMode(ActionMode mode,Menu menu) { restrictSelection(menu); return true; }
                    @Override public boolean onPrepareActionMode(ActionMode mode,Menu menu) { return restrictSelection(menu); }
                    @Override public boolean onActionItemClicked(ActionMode mode,MenuItem item) { return false; }
                    @Override public void onDestroyActionMode(ActionMode mode) {}
                };
                input.setCustomSelectionActionModeCallback(privateActions);
                input.setCustomInsertionActionModeCallback(privateActions);
            }
        }
        requestFocus();
        if (!find.trim().isEmpty()) buildFindPanel(find.trim(),false);
        if (findPattern!=null) {
            refreshFind();
            ViewTreeObserver observer=scroll.getViewTreeObserver();
            observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    ViewTreeObserver target=observer.isAlive() ? observer : scroll.getViewTreeObserver();
                    target.removeOnPreDrawListener(this);
                    if (findPattern!=null && !hits.isEmpty()) scrollToHit(false);
                    return true;
                }
            });
        }
    }

    static Pattern findPattern(String query) {
        return Pattern.compile(Pattern.quote(query),Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private void buildFindPanel(String find,boolean focus) {
        if (findPanel!=null) {
            if (focus) focusFindInput();
            return;
        }
        findPanel=new FrameLayout(host);
        findBackdrop=d.floatingSurface(findPanel,scroll,d.paper,20,false);
        LinearLayout row=d.row();
        row.setPadding(d.dp(6),0,d.dp(4),0);
        Design.Glyph icon=new Design.Glyph(d.context,"search",d.muted); icon.scale=17;
        row.addView(icon,new LayoutParams(d.dp(27),d.dp(44)));
        findInput=new EditText(d.context);
        findInput.setSingleLine(true);
        findInput.setTextSize(15);
        findInput.setTextColor(d.text);
        findInput.setHintTextColor(d.muted);
        findInput.setHint(t(R.string.ui_find_in_note));
        findInput.setContentDescription(t(R.string.ui_find_in_note));
        findInput.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        findInput.setPadding(0,0,0,0);
        findInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        findInput.setSaveEnabled(false);
        findInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        findInput.setTextClassifier(android.view.textclassifier.TextClassifier.NO_OP);
        findInput.setText(find);
        row.addView(findInput,new LayoutParams(0,d.dp(48),1f));
        findCount=d.label("",12,d.muted,Design.MEDIUM);
        findCount.setSingleLine();
        findCount.setMaxWidth(d.dp(62));
        findCount.setEllipsize(TextUtils.TruncateAt.END);
        findCount.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        row.addView(findCount,new LayoutParams(-2,-2));
        findPrevious=d.button("down",t(R.string.ui_find_previous),d.text,() -> moveHit(-1));
        findPrevious.setRotation(180);
        findNext=d.button("down",t(R.string.ui_find_next),d.text,() -> moveHit(1));
        row.addView(findPrevious,new LayoutParams(d.dp(44),d.dp(48)));
        row.addView(findNext,new LayoutParams(d.dp(44),d.dp(48)));
        row.addView(d.button("close",t(R.string.ui_close_find),d.text,this::closeFind),
            new LayoutParams(d.dp(44),d.dp(48)));
        findPanel.addView(row,new FrameLayout.LayoutParams(-1,-1));
        FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(-1,d.dp(52),Gravity.TOP);
        params.setMargins(d.dp(12),d.dp(8),d.dp(12),0);
        findViewport.addView(findPanel,params);
        scroll.setPadding(0,d.dp(62),0,0);
        findInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence text,int start,int before,int count) {
                findPattern=text.length()==0 ? null : findPattern(text.toString());
                activeHit=0;
                handler.removeCallbacks(refreshFind);
                handler.postDelayed(refreshFind,85);
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        findInput.setOnEditorActionListener((view,action,event) -> {
            if (action!=EditorInfo.IME_ACTION_SEARCH) return false;
            host.hideKeyboard();
            if (!hits.isEmpty()) scrollToHit(true);
            return true;
        });
        findPattern=find.isEmpty() ? null : findPattern(find);
        activeHit=0;
        refreshFind();
        if (d.animate() && focus) {
            findPanel.setAlpha(0f);
            findPanel.setTranslationY(-d.dp(6));
            findPanel.animate().alpha(1f).translationY(0).setDuration(180).setInterpolator(Design.EASE).start();
        }
        if (focus) focusFindInput();
    }

    private void focusFindInput() {
        EditText input=findInput;
        input.requestFocus();
        input.post(() -> {
            if (findInput==input && input.hasFocus()) host.showKeyboard(input);
        });
    }

    static CharSequence titleFilter(CharSequence source,int start,int end,Spanned dest,int from,int to) {
        if (start==end) return null;
        String prefix=dest.subSequence(0,from).toString(), suffix=dest.subSequence(to,dest.length()).toString();
        String inserted=source.subSequence(start,end).toString();
        int limit=Math.max(200,graphemes(dest.toString()));
        if (graphemes(prefix+inserted+suffix)<=limit) return null;
        android.icu.text.BreakIterator boundaries=android.icu.text.BreakIterator.getCharacterInstance(Locale.ROOT);
        boundaries.setText(inserted);
        int cut=0, count=0;
        while (count<limit+2) {
            int next=boundaries.next();
            if (next==android.icu.text.BreakIterator.DONE) break;
            cut=next;
            count++;
        }
        while (cut>0 && graphemes(prefix+inserted.substring(0,cut)+suffix)>limit) cut=boundaries.preceding(cut);
        return source.subSequence(start,start+Math.max(0,cut));
    }

    private static int graphemes(String text) {
        android.icu.text.BreakIterator boundaries=android.icu.text.BreakIterator.getCharacterInstance(Locale.ROOT);
        boundaries.setText(text);
        int count=0;
        while (boundaries.next()!=android.icu.text.BreakIterator.DONE) count++;
        return count;
    }

    private void clearHits() {
        for (SearchHit hit:hits) hit.field.getText().removeSpan(hit.span);
        hits.clear();
    }

    private void closeFind() {
        findPattern=null;
        handler.removeCallbacks(refreshFind);
        clearHits();
        if (findPanel==null) return;
        FrameLayout closing=findPanel;
        if (findInput.hasFocus()) { host.hideKeyboard(); requestFocus(); }
        findInput.getText().clearSpans();
        findPanel=null; findInput=null; findBackdrop=null;
        scroll.setPadding(0,0,0,0);
        scroll.setClipToPadding(false);
        closing.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        closing.animate().cancel();
        if (d.animate()) closing.animate().alpha(0f).setDuration(125)
            .withEndAction(() -> findViewport.removeView(closing)).start();
        else findViewport.removeView(closing);
    }

    private void refreshFind() {
        if (findPanel==null) return;
        clearHits();
        if (findPattern==null) { updateFindCount(); return; }
        for (EditText field:new EditText[]{title,body}) {
            Matcher matcher=findPattern.matcher(field.getText());
            while (matcher.find()) hits.add(new SearchHit(field,matcher.start(),matcher.end()));
        }
        activeHit=Math.max(0,Math.min(activeHit,hits.size()-1));
        for (int i=0;i<hits.size();i++) paintHit(i);
        updateFindCount();
    }

    private void paintHit(int index) {
        SearchHit hit=hits.get(index);
        Editable text=hit.field.getText();
        if (hit.span!=null) text.removeSpan(hit.span);
        hit.span=new BackgroundColorSpan(index==activeHit ? (d.dark ? 0xff555e69 : 0xffb9c5d4) : d.highlight);
        text.setSpan(hit.span,hit.start,hit.end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private void updateFindCount() {
        findCount.setText(hits.isEmpty() ? "0/0" : t(R.string.ui_find_count,activeHit+1,hits.size()));
        findPrevious.setEnabled(hits.size()>1);
        findNext.setEnabled(hits.size()>1);
        findPrevious.setAlpha(hits.size()>1 ? 1f : .45f);
        findNext.setAlpha(hits.size()>1 ? 1f : .45f);
    }

    private void moveHit(int offset) {
        if (handler.hasCallbacks(refreshFind)) {
            handler.removeCallbacks(refreshFind);
            refreshFind();
        }
        if (hits.size()<=1) return;
        int previous=activeHit;
        activeHit=Math.floorMod(activeHit+offset,hits.size());
        paintHit(previous);
        paintHit(activeHit);
        updateFindCount();
        scrollToHit(true);
    }

    private void scrollToHit(boolean animate) {
        SearchHit hit=hits.get(activeHit);
        Layout layout=hit.field.getLayout();
        if (layout==null) return;
        Rect point=new Rect(0,hit.field.getTotalPaddingTop()+layout.getLineTop(layout.getLineForOffset(hit.start)),
            1,hit.field.getTotalPaddingTop()+layout.getLineTop(layout.getLineForOffset(hit.start))+1);
        scroll.offsetDescendantRectToMyCoords(hit.field,point);
        int y=Math.max(0,point.top-Math.max(scroll.getPaddingTop()+d.dp(8),scroll.getHeight()/4));
        if (animate && d.animate()) scroll.smoothScrollTo(0,y);
        else scroll.scrollTo(0,y);
    }

    @Override protected void onDetachedFromWindow() {
        if (tableSheet!=null) tableSheet.dismiss();
        handler.removeCallbacks(refreshFind);
        super.onDetachedFromWindow();
    }

    void discardPrivate() {
        handler.removeCallbacks(save);
        internal=true;
        if (findInput!=null) findInput.getText().clear();
        clearHits();
        title.getText().clear();
        body.getText().clear();
        undo.clear(); redo.clear(); typing.clear();
        assets.removeAllViews();
        suggestions.removeAllViews();
        tagLine.removeAllViews();
        note.title=""; note.body=""; note.cursor=0;
        note.styles=new JSONArray();
        note.tags.clear(); note.attachments.clear();
    }

    void focusNewNote() {
        body.requestFocus();
        body.post(() -> {
            if (host.editor != this || !body.isAttachedToWindow() || !body.hasFocus()) return;
            if (android.os.Build.VERSION.SDK_INT>=30) {
                WindowInsetsController controller=body.getWindowInsetsController();
                if (controller!=null) { controller.show(WindowInsets.Type.ime()); return; }
            }
            host.showKeyboard(body);
        });
    }

    private <V extends EditText> V field(V input, float size, Typeface type, String hint, String description) {
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setPadding(0,d.dp(3),0,d.dp(6));
        input.setTextSize(size); input.setTypeface(type);
        input.setTextColor(d.text); input.setHintTextColor(d.muted);
        d.tuneInput(input); input.setGravity(Gravity.TOP | Gravity.START);
        input.setContentDescription(description);
        input.setHint(hint); input.setIncludeFontPadding(false);
        input.setHorizontallyScrolling(false);
        return input;
    }

    private android.app.AlertDialog tableSheet;

    /** Inserts a ready-made table at the cursor (no questions asked); inside a table it adds a row. */
    private void insertTable() {
        if (readOnly) return;
        Editable value=body.getText();
        String text=value.toString();
        int[] picked=selection();
        int[] range=NoteTable.find(text,picked[0]);
        if (range!=null) { tableAddRow(range); return; }
        String table=NoteTable.write(NoteTable.empty(2,2));
        int start=picked[0], end=picked[1];
        if (start>0 && text.charAt(start-1)!='\n') table="\n"+table;
        boolean needsBreak=end>=text.length() || text.charAt(end)!='\n';
        if (needsBreak) table=table+"\n";
        String insertion=table;
        int caret=start+insertion.length()+(needsBreak ? 0 : 1);
        edit(() -> {
            value.replace(start,end,insertion);
            body.setSelection(Math.min(value.length(),caret));
        });
    }

    private void commitTable(int[] range,String original,List<List<String>> cells) {
        Editable value=body.getText();
        if (range[1]>value.length() || !value.toString().substring(range[0],range[1]).equals(original)) return;
        String table=NoteTable.write(cells);
        edit(() -> {
            value.replace(range[0],range[1],table);
            body.setSelection(Math.min(value.length(),range[0]+table.length()+1));
        });
    }

    private void tableAddRow(int[] range) {
        if (readOnly) return;
        String original=body.getText().toString().substring(range[0],range[1]);
        List<List<String>> cells=NoteTable.parse(original);
        if (cells.size()>=50) return;
        commitTable(range,original,NoteTable.withRow(cells));
    }

    private void tableAddColumn(int[] range) {
        if (readOnly) return;
        String original=body.getText().toString().substring(range[0],range[1]);
        List<List<String>> cells=NoteTable.parse(original);
        if (cells.get(0).size()>=12) return;
        commitTable(range,original,NoteTable.withColumn(cells));
    }

    /** Tapping a cell opens a small editor for that cell, with row / column removal. */
    private void tableEditCell(int[] range,int row,int column) {
        if (readOnly) return;
        String original=body.getText().toString().substring(range[0],range[1]);
        List<List<String>> cells=NoteTable.parse(original);
        if (row>=cells.size() || column>=cells.get(0).size()) return;
        android.app.Dialog dialog=new android.app.Dialog(d.context);
        LinearLayout panel=ModuleUi.panel(d);
        TextView head=d.heading(host.getString(R.string.ui_table_cell),20,d.text);
        head.setPadding(d.dp(6),0,d.dp(6),d.dp(10));
        panel.addView(head,new LinearLayout.LayoutParams(-1,-2));
        EditText field=ModuleUi.field(d,host.getString(R.string.ui_table_cell),cells.get(row).get(column),
            android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setSingleLine(true);
        field.setSelection(field.length());
        panel.addView(field,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout removal=d.row();
        removal.setPadding(0,d.dp(8),0,0);
        if (cells.size()>1) {
            TextView deleteRow=d.action("−  "+host.getString(R.string.ui_delete_row),() -> {
                dialog.dismiss();
                List<List<String>> next=new ArrayList<>(cells);
                next.remove(row);
                commitTable(range,original,next);
            });
            deleteRow.setTextColor(d.danger);
            removal.addView(deleteRow,new LinearLayout.LayoutParams(0,-2,1));
        }
        if (cells.get(0).size()>1) {
            TextView deleteColumn=d.action("−  "+host.getString(R.string.ui_delete_column),() -> {
                dialog.dismiss();
                for (List<String> line:cells) line.remove(column);
                commitTable(range,original,cells);
            });
            deleteColumn.setTextColor(d.danger);
            removal.addView(deleteColumn,new LinearLayout.LayoutParams(0,-2,1));
        }
        panel.addView(removal,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout buttons=d.row();
        buttons.setGravity(android.view.Gravity.END);
        buttons.addView(d.action(host.getString(R.string.ui_cancel),dialog::dismiss));
        Runnable save=() -> {
            dialog.dismiss();
            cells.get(row).set(column,field.getText().toString().replace('\n',' ').trim());
            commitTable(range,original,cells);
        };
        buttons.addView(d.action(host.getString(R.string.ui_done),save));
        field.setOnEditorActionListener((view,action,event) -> { save.run(); return true; });
        panel.addView(buttons,new LinearLayout.LayoutParams(-1,-2));
        ModuleUi.show(host,d,dialog,panel,true);
        field.requestFocus();
    }

    /** Called when the person taps something drawn by a table row. */
    private void tableTap(int lineStart,int hit,int row) {
        int[] range=NoteTable.find(body.getText().toString(),lineStart);
        if (range==null) return;
        if (hit==NoteTable.HIT_ADD_COLUMN) tableAddColumn(range);
        else if (hit==NoteTable.HIT_ADD_ROW) tableAddRow(range);
        else if (hit>=NoteTable.HIT_CELL) tableEditCell(range,row,hit-NoteTable.HIT_CELL);
    }

    /** Creates a table at the cursor, or edits the one the cursor is in. */
    private void tableDialog() {
        if (readOnly) return;
        String text=body.getText().toString();
        int cursor=Math.max(0,body.getSelectionStart());
        int[] range=NoteTable.find(text,cursor);
        List<List<String>> cells=range==null ? NoteTable.empty(3,3) : NoteTable.parse(text.substring(range[0],range[1]));
        LinearLayout grid=d.column();
        int[] focus={-1,-1};
        Runnable[] draw=new Runnable[1];
        draw[0]=() -> {
            grid.removeAllViews();
            for (int r=0;r<cells.size();r++) {
                LinearLayout row=d.row();
                for (int c=0;c<cells.get(r).size();c++) {
                    int y=r,x=c;
                    EditText cell=new EditText(d.context);
                    cell.setText(cells.get(r).get(c));
                    cell.setTextColor(d.text);
                    cell.setHintTextColor(d.muted);
                    cell.setSingleLine(true);
                    cell.setTextSize(14);
                    cell.setPadding(d.dp(10),d.dp(9),d.dp(10),d.dp(9));
                    cell.setMinHeight(d.dp(46));
                    cell.setBackground(d.shape(d.paper,7,d.line));
                    cell.setHint(host.getString(R.string.ui_table_cell));
                    if (r==0) cell.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                    cell.setOnFocusChangeListener((v,has) -> { if (has) { focus[0]=y; focus[1]=x; } });
                    cell.addTextChangedListener(new TextWatcher() {
                        @Override public void beforeTextChanged(CharSequence s,int a,int b,int n) {}
                        @Override public void onTextChanged(CharSequence s,int a,int b,int n) { cells.get(y).set(x,s.toString()); }
                        @Override public void afterTextChanged(Editable e) {}
                    });
                    LinearLayout.LayoutParams cellParams=new LayoutParams(d.dp(124),-2);
                    cellParams.setMargins(d.dp(3),d.dp(3),d.dp(3),d.dp(3));
                    row.addView(cell,cellParams);
                }
                grid.addView(row);
            }
        };
        draw[0].run();
        LinearLayout buttons=d.column();
        int[] labels={R.string.ui_add_row,R.string.ui_add_column,R.string.ui_delete_row,R.string.ui_delete_column};
        for (int i=0;i<4;i+=2) {
            LinearLayout line=d.row();
            for (int k=i;k<i+2;k++) {
                int op=k;
                TextView button=d.action((k==0?"＋  ":k==1?"＋  ":"−  ")+host.getString(labels[k]),() -> {
                    int rows=cells.size(), cols=cells.get(0).size();
                    int y=focus[0]<0 || focus[0]>=rows ? rows-1 : focus[0];
                    int x=focus[1]<0 || focus[1]>=cols ? cols-1 : focus[1];
                    if (op==0 && rows<50) cells.add(y+1,new ArrayList<>(Collections.nCopies(cols,"")));
                    if (op==1 && cols<10) for (List<String> row:cells) row.add(x+1,"");
                    if (op==2 && rows>1) cells.remove(y);
                    if (op==3 && cols>1) for (List<String> row:cells) row.remove(x);
                    focus[0]=focus[1]=-1;
                    draw[0].run();
                });
                button.setTextColor(k<2?d.accent:d.danger);
                line.addView(button,new LayoutParams(0,-2,1));
            }
            buttons.addView(line,new LayoutParams(-1,-2));
        }
        LinearLayout panel=d.column();
        buttons.setPadding(0,d.dp(4),0,d.dp(8));
        panel.addView(buttons,new LayoutParams(-1,-2));
        HorizontalScrollView wide=new HorizontalScrollView(host);
        wide.addView(grid);
        panel.addView(wide,new LayoutParams(-1,-2));
        ScrollView tall=new ScrollView(host);
        tall.addView(panel);
        tableSheet=new android.app.AlertDialog.Builder(d.context,d.dark ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setTitle(host.getString(R.string.ui_insert_table))
            .setView(tall)
            .setNegativeButton(host.getString(R.string.ui_cancel),null)
            .setPositiveButton(host.getString(R.string.ui_done),(dialog,which) -> {
                Editable value=body.getText();
                if (!value.toString().equals(text)) return;
                String table=NoteTable.write(cells);
                int start=range==null ? cursor : range[0], end=range==null ? cursor : range[1];
                if (range==null) {
                    if (start>0 && text.charAt(start-1)!='\n') table="\n"+table;
                    if (end==text.length() || text.charAt(end)!='\n') table=table+"\n";
                }
                lastHistory=0; remember(false);
                internal=true;
                value.replace(start,end,table);
                body.setSelection(Math.min(value.length(),start+(table.startsWith("\n") ? 1 : 0)));
                internal=false;
                queueSave();
            }).create();
        if ((host.getWindow().getAttributes().flags & android.view.WindowManager.LayoutParams.FLAG_SECURE)!=0)
            tableSheet.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        tableSheet.show();
    }

    private Design.Glyph addTool(String icon, String label, Runnable click) {
        Design.Glyph tool = d.button(icon, label, barTeal, () -> { host.haptic(this); click.run(); });
        tool.setFocusable(false);
        tool.setBackground(null);
        tool.setStateListAnimator(null);
        tool.drawSelectedState=false;
        FrameLayout cell=new FrameLayout(host);
        cell.addView(tool,new FrameLayout.LayoutParams(-1,-1));
        formatting.addView(cell, new LayoutParams(d.dp(48),d.dp(48),1));
        return tool;
    }

    private void refreshTools() {
        if (textTool==null || readOnly) return;
        Editable contents=body.getText();
        int cursor=Math.max(0,body.getSelectionStart());
        int end=Math.max(cursor,body.getSelectionEnd());
        if (cursor==end) cursor=Math.max(0,cursor-1);
        boolean formatted=false;
        for (String kind : new String[]{"b","i","u","s","mark","code","link"}) {
            Boolean typingStyle=typing.get(kind);
            boolean active=cursor!=end && RichText.covers(contents,kind,cursor,end);
            if (typingStyle!=null ? typingStyle : active) { formatted=true; break; }
        }
        textTool.setSelected(formatted);
        int line=lineStart(contents,Math.max(0,body.getSelectionStart()));
        String prefix=marker(contents.subSequence(line,lineEnd(contents,line)).toString());
        checkTool.setSelected(prefix.equals(RichText.OPEN) || prefix.equals(RichText.DONE));
        listTool.setSelected((!prefix.isEmpty() && !checkTool.isSelected()) || pendingBlock!=null);
    }

    void moveToolsWithIme(int offset) { editorControls.setTranslationY(offset); }

    void refreshGlass() {
        if (toolbarBackdrop!=null) toolbarBackdrop.refresh();
        if (findBackdrop!=null) findBackdrop.refresh();
    }

    boolean dismissFind() {
        if (findPanel==null) return false;
        closeFind();
        return true;
    }

    void setKeyboard(boolean visible) {
        if (keyboard == visible) return;
        keyboard = visible;
        refreshSuggestions();
    }

    void refreshDetails() {
        setBackgroundColor(d.editorColor(note));
        date.setText(host.fullDate(note.modified));
        date.setMaxLines(1);
        date.setEllipsize(TextUtils.TruncateAt.END);
        tagLine.removeAllViews();
        StringBuilder line = new StringBuilder(note.folder);
        for (String tag : note.tags) {
            if (line.length() > 0) line.append("  ·  ");
            line.append('#').append(tag);
        }
        if (line.length() == 0) { tagLine.setVisibility(GONE); return; }
        tagLine.setVisibility(VISIBLE);
        TextView names = d.label(line.toString(), 13, d.muted, Design.MEDIUM);
        names.setPadding(0,0,0,d.dp(14));
        tagLine.addView(names, new LayoutParams(-1,-2));
    }

    void refreshAssets() {
        assets.removeAllViews();
        refreshGlass();
        for (NotesStore.Attachment a : note.attachments) {
            boolean image=a.mime.startsWith("image/");
            LinearLayout tile=d.column();
            tile.setBackground(d.shape(d.inset,15,0));
            tile.setClipToOutline(true);
            LayoutParams params = new LayoutParams(-1,-2); params.topMargin = d.dp(12);
            assets.addView(tile,params);
            if (image) {
                ImageView thumbnail = new ImageView(host);
                thumbnail.setScaleType(ImageView.ScaleType.FIT_CENTER);
                thumbnail.setAdjustViewBounds(true);
                thumbnail.setMaxHeight(d.dp(340));
                thumbnail.setContentDescription(t(R.string.ui_open) + a.name);
                thumbnail.setOnClickListener(v -> host.showAttachment(a));
                tile.addView(thumbnail,new LayoutParams(-1,-2));
                host.loadImage(a,thumbnail,1200,note.protectedNote());
            }
            LinearLayout controls=d.row();
            LinearLayout details=d.row();
            details.setPadding(d.dp(5),d.dp(4),d.dp(6),d.dp(4));
            details.setMinimumHeight(d.dp(48));
            details.setBackground(d.touch(Color.TRANSPARENT,12));
            details.setOnClickListener(v -> host.showAttachment(a));
            Design.Glyph glyph = new Design.Glyph(host,image ? "image" : "clip",d.muted);
            glyph.scale=17;
            details.addView(glyph,new LayoutParams(d.dp(33),d.dp(33)));
            TextView name=d.label(a.name,13,d.text,Design.MEDIUM);
            name.setMaxLines(2); name.setEllipsize(TextUtils.TruncateAt.END);
            details.addView(name,new LayoutParams(0,-2,1));
            controls.addView(details,new LayoutParams(0,-2,1));
            Design.Glyph options=d.button("more",t(R.string.ui_attachment_actions)+a.name,d.muted,
                () -> host.attachmentMenu(note,a,readOnly));
            options.scale=18;
            controls.addView(options,new LayoutParams(d.dp(48),d.dp(48)));
            tile.addView(controls,new LayoutParams(-1,-2));
        }
    }

    private boolean caretQueued;
    /** Switches between writing and reading without reloading the note. */
    void setReading(boolean on) {
        if (readOnly || on==reading) return;
        flush();
        reading=on;
        host.hideKeyboard();
        if (on) {
            bodyFilters=body.getFilters();
            titleFilters=title.getFilters();
            android.text.InputFilter lock=(source,s,e,dest,ds,de) -> dest.subSequence(ds,de);
            body.setFilters(new android.text.InputFilter[]{lock});
            title.setFilters(new android.text.InputFilter[]{lock});
            body.setShowSoftInputOnFocus(false);
            title.setShowSoftInputOnFocus(false);
            body.setCursorVisible(false);
            title.setCursorVisible(false);
            body.clearFocus();
            title.clearFocus();
            editorControls.setVisibility(View.GONE);
            scroll.setPadding(0,0,0,0);
        } else {
            body.setFilters(bodyFilters);
            title.setFilters(titleFilters);
            body.setShowSoftInputOnFocus(true);
            title.setShowSoftInputOnFocus(true);
            body.setCursorVisible(true);
            title.setCursorVisible(true);
            editorControls.setVisibility(View.VISIBLE);
            editorControls.requestLayout();
        }
        readButton.setVisibility(on ? View.GONE : View.VISIBLE);
        writeButton.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private void keepCaretVisible() {
        if (reading) return;
        if (caretQueued || body==null || !body.hasFocus()) return;
        caretQueued=true;
        body.postOnAnimation(() -> {
            caretQueued=false;
            if (!body.hasFocus() || body.getLayout()==null || body.getSelectionEnd()<0) return;
            android.text.Layout layout=body.getLayout();
            int line=layout.getLineForOffset(body.getSelectionEnd());
            android.graphics.Rect bounds=new android.graphics.Rect(0,
                layout.getLineTop(line)+body.getTotalPaddingTop(),1,
                layout.getLineBottom(line)+body.getTotalPaddingTop()+d.dp(6));
            scroll.offsetDescendantRectToMyCoords(body,bounds);
            int bottom=scroll.getScrollY()+scroll.getHeight()-scroll.getPaddingBottom();
            if (bounds.bottom>bottom) scroll.scrollBy(0,bounds.bottom-bottom);
        });
    }

    private void renumberLists(Editable text,int start,int finish) {
        int anchor=Selection.getSelectionStart(text), focus=Selection.getSelectionEnd(text);
        int first=lineStart(text,start);
        while (first>0) {
            int prior=lineStart(text,first-1);
            if (!NUMBERED.matcher(text.subSequence(prior,first-1)).find()) break;
            first=prior;
        }
        long expected=0;
        // A list that follows other numbered lines (separated by text) keeps its own starting number;
        // only the very first list of the note is restarted at 1.
        boolean earlierList=false;
        for (int pos=0;pos<first && !earlierList;) {
            int end=lineEnd(text,pos);
            if (NUMBERED.matcher(text.subSequence(pos,end)).find()) earlierList=true;
            pos=end+1;
        }
        int boundary=lineEnd(text,finish);
        for (int pos=first;pos<text.length();) {
            int end=lineEnd(text,pos);
            Matcher marker=NUMBERED.matcher(text.subSequence(pos,end));
            if (marker.find()) {
                if (expected==0) {
                    long own=Long.parseLong(marker.group(1));
                    expected=earlierList || own==1 ? own : 1;
                    earlierList=true;
                }
                String number=Long.toString(expected++);
                if (!number.equals(marker.group(1))) {
                    int delta=number.length()-marker.group(1).length();
                    int digitEnd=pos+marker.group(1).length();
                    anchor=numberOffset(anchor,pos,digitEnd,delta);
                    focus=numberOffset(focus,pos,digitEnd,delta);
                    text.replace(pos,digitEnd,number);
                    end+=delta;
                    boundary+=delta;
                }
            } else {
                expected=0;
                if (pos>boundary) break;
            }
            pos=end+1;
        }
        if (anchor>=0 && focus>=0 &&
            (anchor!=Selection.getSelectionStart(text) || focus!=Selection.getSelectionEnd(text)))
            Selection.setSelection(text,anchor,focus);
    }

    private static int numberOffset(int offset,int start,int end,int delta) {
        if (offset<=start) return offset;
        return offset<end ? end+delta : offset+delta;
    }

    private TextWatcher watcher(boolean contents) {
        return new TextWatcher() {
            private boolean structural;
            private int joinedNumberLength;
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                if (internal || reading) return;
                editStart=start; editCount=after;
                structural=contents && (start-lineStart(s,start)<12 ||
                    count>0 && lineEnd(s,start)<start+count);
                joinedNumberLength=0;
                if (contents && count==1 && after==0 && s.charAt(start)=='\n' &&
                    NUMBERED.matcher(s.subSequence(lineStart(s,start),start)).find()) {
                    Matcher following=NUMBERED.matcher(s.subSequence(start+1,lineEnd(s,start+1)));
                    if (following.find()) joinedNumberLength=following.end();
                }
                remember(false);
            }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable value) {
                if (internal || reading) return;
                internal = true;
                if (contents) {
                    int end = Math.min(value.length(), editStart + editCount);
                    if (editCount > 0) {
                        if (BaseInputConnectionHelper.compositionEnd(value)<0) {
                            for (Map.Entry<String,Boolean> mode : typing.entrySet()) {
                                if (mode.getValue()) RichText.extend(value,mode.getKey(),"",editStart,end,d);
                                else RichText.clear(value,mode.getKey(),editStart,end);
                            }
                            String block=pendingBlock;
                            int blockStart=lineStart(value,editStart);
                            boolean headingCandidate=blockStart<value.length() && value.charAt(blockStart)=='#';
                            if (markdownMode) {
                                // Markdown mode keeps whatever is typed or pasted exactly as text.
                            } else if (editCount>1 && (!headingCandidate || lineStart(value,end)!=blockStart)) {
                                int begin=editStart, finish=end;
                                String raw=value.subSequence(begin,finish).toString();
                                if (raw.length()<=96_000) {
                                    CharSequence rendered=MarkdownInput.render(raw,d,false,begin==blockStart);
                                    if (rendered!=null) value.replace(begin,finish,rendered);
                                }
                            } else if (editCount==1) markdown(value,end);
                            if (block!=null && block.equals(pendingBlock) &&
                                (headingLine<0 || headingLine==blockStart)) {
                                int blockEnd=lineEnd(value,blockStart);
                                if (blockEnd>blockStart) RichText.extend(value,block,"",blockStart,blockEnd,d);
                                if (lineStart(value,Math.min(value.length(),end))!=blockStart) pendingBlock=null;
                            }
                        }
                    }
                    if (BaseInputConnectionHelper.compositionEnd(value)<0) {
                        if (joinedNumberLength>0 && editStart+joinedNumberLength<=value.length())
                            value.delete(editStart,editStart+joinedNumberLength);
                        if (structural || editCount>1 || editCount==1 && end>0 && end<=value.length() && value.charAt(end-1)=='\n')
                            renumberLists(value,editStart,Math.min(value.length(),end));
                        decorate(value,lineStart(value,editStart),lineEnd(value,Math.min(value.length(),end))+1);
                    }
                    int changedLine=lineStart(value,editStart);
                    if (headingLine>=0 && (pendingBlock==null || headingLine!=changedLine)) {
                        pendingBlock=null;
                        headingLine=-1;
                    }
                    if (changedLine<value.length() && value.charAt(changedLine)=='#')
                        queueHeading(changedLine);
                    keepCaretVisible();
                }
                internal = false;
                queueSave();
                if (contents) body.post(EditorPane.this::refreshSuggestions);
            }
        };
    }

    private void markdown(Editable text, int cursor) {
        int start = lineStart(text,cursor);
        if (cursor <= 0) return;
        char last = text.charAt(cursor - 1);
        if (last == '\n') {
            int preceding = lineStart(text,cursor-1);
            String line = text.subSequence(preceding,cursor-1).toString();
            if (line.equals("---")) {
                text.replace(preceding,cursor-1,RichText.RULE);
                return;
            }
            String prefix = marker(line);
            if (!prefix.isEmpty() && prefix.length() == line.length() && lineEnd(text,cursor)==cursor) {
                text.delete(preceding,cursor);
                pendingBlock = null;
                return;
            }
            if (!prefix.isEmpty()) {
                if (prefix.equals(RichText.DONE)) prefix = RichText.OPEN;
                Matcher ordered=NUMBERED.matcher(prefix);
                if (ordered.matches()) {
                    Matcher existing=NUMBERED.matcher(text.subSequence(cursor,lineEnd(text,cursor)));
                    if (existing.find()) {
                        pendingBlock=null;
                        return;
                    }
                    prefix=(Long.parseLong(ordered.group(1))+1)+". ";
                }
                text.insert(cursor,prefix);
            }
            pendingBlock = null;
            return;
        }
        if (cursor-start>8192) return;
        String line = text.subSequence(start,cursor).toString();
        Matcher prefix = MARKDOWN_PREFIX.matcher(line);
        if (last == ' ' && (line.equals("• [ ] ") || line.equals("• [x] "))) {
            text.replace(start,cursor,line.equals("• [x] ") ? RichText.DONE : RichText.OPEN);
            return;
        }
        if (last == ' ' && prefix.matches()) {
            String type = prefix.group(1);
            if (!type.matches("[0-9]+\\.")) {
                String replacement = type.equals(">") ? RichText.QUOTE : type.equals("- [x]") ? RichText.DONE :
                    type.equals("- [ ]") ? RichText.OPEN : RichText.BULLET;
                text.replace(start,cursor,replacement);
            }
            return;
        }
        Matcher inline = MARKDOWN_INLINE.matcher(line);
        if (inline.find() && !inline.group(2).trim().isEmpty()) {
            int a = start + inline.start();
            String type = inline.group(1);
            if (a>start && (text.charAt(a-1)=='\\' || type.startsWith("_") && Character.isLetterOrDigit(text.charAt(a-1)))) return;
            CharSequence middle = new SpannableString(text.subSequence(start+inline.start(2),start+inline.end(2)));
            text.replace(a,cursor,middle);
            if (type.length()>=2 && (type.startsWith("*") || type.startsWith("_")))
                RichText.extend(text,"b","",a,a+middle.length(),d);
            if (type.length()!=2 || type.equals("~~"))
                RichText.extend(text,type.equals("~~") ? "s" : type.equals("`") ? "code" : "i","",a,a+middle.length(),d);
        }
    }

    private void queueHeading(int offset) {
        pendingHeadingEdit=offset;
        if (!handler.hasCallbacks(formatHeading)) handler.post(formatHeading);
    }

    private void formatPendingHeading() {
        handler.removeCallbacks(formatHeading);
        if (pendingHeadingEdit<0 || readOnly || internal) return;
        int offset=pendingHeadingEdit;
        pendingHeadingEdit=-1;
        if (host.editor!=this) return;
        Editable text=body.getText();
        if (BaseInputConnectionHelper.compositionEnd(text)>=0) return;
        int start=lineStart(text,offset);
        if (start>=text.length() || text.charAt(start)!='#') return;
        int end=lineEnd(text,start);
        if (end-start>8192) return;
        Matcher marker=MarkdownInput.HEADING.matcher(text.subSequence(start,end));
        if (!marker.find() || marker.end()==end-start) return;
        int prefix=marker.end();
        String kind="h"+marker.group(1).length();
        int anchor=Selection.getSelectionStart(text), caret=Selection.getSelectionEnd(text);
        internal=true;
        try {
            text.delete(start,start+prefix);
            end-=prefix;
            for (int i=1;i<=6;i++) RichText.clear(text,"h"+i,start,end);
            RichText.extend(text,kind,"",start,end,d);
            if (anchor>=0 && caret>=0)
                Selection.setSelection(text,afterHeadingPrefix(anchor,start,prefix),
                    afterHeadingPrefix(caret,start,prefix));
            if (caret>=start+prefix && caret<=end+prefix) {
                headingLine=start;
                pendingBlock=kind;
            }
        } finally { internal=false; }
        queueSave();
    }

    private static int afterHeadingPrefix(int offset,int start,int prefix) {
        return offset<=start ? offset : Math.max(start,offset-prefix);
    }

    private static final class BaseInputConnectionHelper {
        static int compositionEnd(Spannable text) { return android.view.inputmethod.BaseInputConnection.getComposingSpanEnd(text); }
    }

    private static int lineStart(CharSequence text, int at) {
        for (int i = Math.min(at,text.length())-1; i >= 0; i--) if (text.charAt(i) == '\n') return i+1;
        return 0;
    }
    private static int lineEnd(CharSequence text, int at) {
        for (int i = Math.max(0,at); i < text.length(); i++) if (text.charAt(i) == '\n') return i;
        return text.length();
    }
    private static String marker(String line) {
        for (String prefix : new String[]{RichText.BULLET,RichText.OPEN,RichText.DONE,RichText.QUOTE})
            if (line.startsWith(prefix)) return prefix;
        Matcher numbered = NUMBERED.matcher(line);
        return numbered.find() ? numbered.group() : "";
    }

    private Draft snapshot() {
        return new Draft(title.getText().toString(),body.getText().toString(),RichText.encode(body.getText()),
            Math.max(0,body.getSelectionStart()),Math.max(0,body.getSelectionEnd()));
    }
    private void remember(boolean force) {
        long time = android.os.SystemClock.elapsedRealtime();
        if (force || time - lastHistory > 600 || undo.isEmpty()) {
            if (undo.size() >= 50) undo.removeLast();
            undo.push(snapshot());
        }
        lastHistory = force ? 0 : time;
        redo.clear();
    }
    private void travel(Deque<Draft> from, Deque<Draft> to) {
        if (from.isEmpty()) { host.message(t(R.string.ui_nothing_to_undo)); return; }
        Draft next = from.pop();
        to.push(snapshot());
        internal = true;
        title.setText(next.title);
        body.setText(markdownMode ? MarkdownHighlight.highlight(next.body,d) : RichText.decode(next.body,next.styles,d));
        body.setSelection(Math.min(next.start,body.length()),Math.min(next.end,body.length()));
        typing.clear(); pendingBlock = null; headingLine=-1; pendingHeadingEdit=-1; lastHistory = 0;
        internal = false;
        queueSave();
    }
    private void queueSave() {
        if (findPattern!=null) {
            handler.removeCallbacks(refreshFind);
            handler.post(refreshFind);
        }
        refreshGlass();
        refreshTools();
        if (!handler.hasCallbacks(save)) handler.postDelayed(save,92);
    }

    void flush() {
        formatPendingHeading();
        handler.removeCallbacks(save);
        if (readOnly) return;
        Draft s = snapshot();
        boolean changed = !s.title.equals(note.title) || !s.body.equals(note.body) || !s.styles.toString().equals(note.styles.toString());
        boolean cursorChanged = note.cursor != s.end;
        note.title = s.title; note.body = s.body; note.styles = s.styles; note.cursor = s.end;
        host.saveDraft(note, changed, cursorChanged);
        if (changed) date.setText(host.fullDate(note.modified));
    }

    private void formats() {
        host.sheet(t(R.string.ui_text_format),
            host.under(t(R.string.ui_typeface),format("bold",t(R.string.ui_bold),"b")),
            format("italic",t(R.string.ui_italic),"i"),
            format("underline",t(R.string.ui_underline),"u"),
            format("strike",t(R.string.ui_strikethrough),"s"),
            host.under(t(R.string.ui_highlights_and_links),format("highlight",t(R.string.ui_highlight),"mark")),
            format("code",t(R.string.ui_inline_code),"code"),
            host.editorChoice("link",t(R.string.ui_link),inlineActive("link"),this::link));
    }

    private MainActivity.Item format(String icon,String label,String kind) {
        return host.editorChoice(icon,label,inlineActive(kind),() -> inline(kind,""));
    }

    private boolean inlineActive(String kind) {
        int[] range=selection();
        if (range[0]!=range[1]) return RichText.covers(body.getText(),kind,range[0],range[1]);
        Boolean next=typing.get(kind);
        return next!=null ? next : range[0]>0 && RichText.covers(body.getText(),kind,range[0]-1,range[0]);
    }

    private void blocks() {
        String style=selectedBlockStyle();
        ArrayList<MainActivity.Item> actions=new ArrayList<>();
        actions.add(host.under(t(R.string.ui_text),host.editorChoice("text",t(R.string.ui_plain_text),"".equals(style),() -> block(""))));
        actions.add(host.editorChoice("heading",t(R.string.ui_heading_1),"h1".equals(style),() -> block("h1")));
        actions.add(host.editorChoice("heading",t(R.string.ui_heading_2),"h2".equals(style),() -> block("h2")));
        actions.add(host.editorChoice("heading",t(R.string.ui_heading_3),"h3".equals(style),() -> block("h3")));
        actions.add(host.under(t(R.string.ui_lists),host.editorChoice("list",t(R.string.ui_bulleted_list),RichText.BULLET.equals(style),() -> lineStyle(RichText.BULLET))));
        actions.add(host.editorChoice("ordered",t(R.string.ui_numbered_list),"1. ".equals(style),() -> lineStyle("1. ")));
        actions.add(host.editorChoice("box",t(R.string.ui_checklist),RichText.OPEN.equals(style),() -> lineStyle(RichText.OPEN)));
        Editable text=body.getText();
        int start=lineStart(text,selection()[0]);
        String current=marker(text.subSequence(start,lineEnd(text,start)).toString());
        if (current.equals(RichText.OPEN) || current.equals(RichText.DONE)) {
            actions.add(host.item("check",current.equals(RichText.DONE) ? t(R.string.ui_uncheck) : t(R.string.ui_mark_complete),() -> toggleCheck(start)));
        }
        actions.add(host.under(t(R.string.ui_blocks),host.editorChoice("quote",t(R.string.ui_quote),RichText.QUOTE.equals(style),() -> lineStyle(RichText.QUOTE))));
        actions.add(host.item("rule",t(R.string.ui_divider),this::rule));
        actions.add(host.editorChoice("code",t(R.string.ui_code_block),"codeblock".equals(style),() -> block("codeblock")));
        actions.add(host.item("table",t(R.string.ui_insert_table),() -> post(this::insertTable)));
        host.sheet(t(R.string.ui_paragraph_style),actions.toArray(new MainActivity.Item[0]));
    }

    private String selectedBlockStyle() {
        Editable text=body.getText();
        int[] range=selection();
        int start=lineStart(text,range[0]);
        int last=lineStart(text,Math.max(range[0],range[1]-1));
        String style=lineKind(text,start);
        for (int end=lineEnd(text,start); end<last; end=lineEnd(text,end+1)) {
            if (!style.equals(lineKind(text,end+1))) return null;
        }
        return style;
    }

    private String lineKind(Editable text,int start) {
        int end=lineEnd(text,start);
        String prefix=marker(text.subSequence(start,end).toString());
        if (prefix.equals(RichText.DONE)) return RichText.OPEN;
        if (!prefix.isEmpty()) return Character.isDigit(prefix.charAt(0)) ? "1. " : prefix;
        if (start==end && pendingBlock!=null) return pendingBlock;
        for (String kind : new String[]{"h1","h2","h3","h4","h5","h6","codeblock"}) {
            if (start<end && RichText.covers(text,kind,start,end)) return kind;
        }
        return "";
    }

    private int[] selection() {
        int a = Math.max(0,body.getSelectionStart()), b = Math.max(0,body.getSelectionEnd());
        return new int[]{Math.min(a,b),Math.max(a,b)};
    }
    private void returnToText() {
        if (body.hasFocus()) return;
        body.requestFocus();
    }

    private void decorate(Editable value,int from,int to) {
        if (markdownMode) MarkdownHighlight.apply(value,d,from,to);
        else RichText.decorate(value,d,from,to);
    }

    // ---------------------------------------------------------------- Markdown mode

    /** Switches this note between rich text and raw Markdown without losing content. */
    void toggleMarkdown() {
        if (readOnly) return;
        flush();
        boolean on=!markdownMode;
        String text;
        org.json.JSONArray styles;
        if (on) {
            NotesStore.Note copy=new NotesStore.Note();
            copy.body=note.body;
            copy.styles=note.styles;
            text=RichText.markdown(copy);
            styles=new org.json.JSONArray();
        } else {
            CharSequence rendered=MarkdownInput.render(note.body,d,false);
            if (rendered instanceof MarkdownInput.Parsed) {
                text=((MarkdownInput.Parsed)rendered).text.toString();
                styles=((MarkdownInput.Parsed)rendered).runs;
            } else { text=rendered.toString(); styles=new org.json.JSONArray(); }
        }
        remember(false);
        note.markdown=on;
        note.body=text;
        note.styles=styles;
        markdownMode=on;
        internal=true;
        try { body.setText(on ? MarkdownHighlight.highlight(text,d) : RichText.decode(text,styles,d)); }
        finally { internal=false; }
        typing.clear();
        refreshTools();
        queueSave();
    }

    private void markdownInline(String kind) {
        String open, close;
        switch (kind) {
            case "bold": open=close="**"; break;
            case "italic": open=close="*"; break;
            case "strike": open=close="~~"; break;
            case "code": open=close="`"; break;
            case "highlight": open=close="=="; break;
            case "underline": open="<u>"; close="</u>"; break;
            default: return;
        }
        int[] picked=selection();
        Editable text=body.getText();
        String o=open, c=close;
        edit(() -> {
            if (picked[0]!=picked[1]) {
                String selected=text.subSequence(picked[0],picked[1]).toString();
                boolean wrapped=selected.length()>=o.length()+c.length() && selected.startsWith(o) && selected.endsWith(c);
                if (wrapped) {
                    String inner=selected.substring(o.length(),selected.length()-c.length());
                    text.replace(picked[0],picked[1],inner);
                    body.setSelection(picked[0],picked[0]+inner.length());
                } else {
                    text.replace(picked[0],picked[1],o+selected+c);
                    body.setSelection(picked[0]+o.length(),picked[0]+o.length()+selected.length());
                }
            } else {
                text.insert(picked[0],o+c);
                body.setSelection(picked[0]+o.length());
            }
        });
    }

    /** Adds or removes a Markdown line prefix ("# ", "- ", "> ", "1. ") on the selected lines. */
    private void markdownPrefix(String prefix) {
        int[] picked=selection();
        Editable text=body.getText();
        int first=lineStart(text,picked[0]);
        int last=lineEnd(text,picked[1]>picked[0] ? picked[1]-1 : picked[1]);
        String[] lines=text.subSequence(first,last).toString().split("\n",-1);
        boolean all=!prefix.isEmpty();
        for (String line:lines) if (!line.startsWith(prefix.equals("1. ") ? "1. " : prefix)) all=false;
        StringBuilder out=new StringBuilder();
        int number=1;
        for (int i=0;i<lines.length;i++) {
            String clean=lines[i].replaceFirst("^(#{1,6} |[-*+] \\[[ xX]\\] |[-*+] |\\d+\\. |> )","");
            if (i>0) out.append('\n');
            if (all || prefix.isEmpty()) out.append(clean);
            else out.append(prefix.equals("1. ") ? (number++)+". " : prefix).append(clean);
        }
        String result=out.toString();
        edit(() -> {
            text.replace(first,last,result);
            body.setSelection(first,first+result.length());
        });
    }

    private void markdownFence() {
        int[] picked=selection();
        Editable text=body.getText();
        int first=lineStart(text,picked[0]);
        int last=lineEnd(text,picked[1]>picked[0] ? picked[1]-1 : picked[1]);
        String inner=text.subSequence(first,last).toString();
        String fenced="```\n"+inner+"\n```";
        edit(() -> {
            text.replace(first,last,fenced);
            body.setSelection(first+4,first+4+inner.length());
        });
    }

    private void inline(String kind, String value) {
        if (markdownMode) { markdownInline(kind); return; }
        int[] selected = selection();
        Editable text = body.getText();
        int start = selected[0], end = selected[1];
        int caretStart = start, caretEnd = end;
        if (start == end) {
            // No selection: format the word under the cursor right away so the change is visible at once.
            int wordStart = start, wordEnd = end;
            while (wordStart > 0 && Character.isLetterOrDigit(text.charAt(wordStart-1))) wordStart--;
            while (wordEnd < text.length() && Character.isLetterOrDigit(text.charAt(wordEnd))) wordEnd++;
            if (wordEnd > wordStart && !kind.equals("link")) { start = wordStart; end = wordEnd; }
            else {
                // Empty spot: the style applies to what is typed next.
                boolean active = typing.containsKey(kind) ? typing.get(kind) :
                    start > 0 && RichText.covers(text,kind,start-1,start);
                typing.put(kind,!active);
                refreshTools();
                returnToText();
                return;
            }
        }
        remember(true);
        boolean remove = RichText.covers(text,kind,start,end) && !kind.equals("link");
        RichText.clear(text,kind,start,end);
        if (!remove) RichText.extend(text,kind,value,start,end,d);
        returnToText();
        body.setSelection(caretStart,caretEnd);
        body.invalidate();
        refreshTools();
        queueSave();
    }
    private void link() {
        if (markdownMode) {
            int[] picked=selection();
            Editable text=body.getText();
            String label=picked[0]!=picked[1] ? text.subSequence(picked[0],picked[1]).toString() : "link";
            edit(() -> { text.replace(picked[0],picked[1],"["+label+"](https://)"); body.setSelection(picked[0]+label.length()+4,picked[0]+label.length()+12); });
            return;
        }
        int[] selection = selection();
        host.input(t(R.string.ui_link),"https://", "", raw -> {
            String url = host.webUrl(raw);
            if (url == null) { host.message(t(R.string.ui_enter_an_http_or_https_address)); return; }
            if (selection[0] == selection[1]) {
                edit(() -> {
                    body.getText().insert(selection[0],url);
                    RichText.set(body.getText(),"link",url,selection[0],selection[0]+url.length(),d);
                    body.setSelection(selection[0]+url.length());
                });
            } else {
                body.setSelection(selection[0],selection[1]);
                inline("link",url);
            }
        });
    }

    private void block(String type) {
        if (markdownMode) {
            if (type.equals("h1")) markdownPrefix("# ");
            else if (type.equals("h2")) markdownPrefix("## ");
            else if (type.equals("h3")) markdownPrefix("### ");
            else if (type.equals("quote")) markdownPrefix("> ");
            else if (type.equals("codeblock")) markdownFence();
            else markdownPrefix("");
            return;
        }
        int[] selected = selection();
        Editable text = body.getText();
        int start = lineStart(text,selected[0]), end = lineEnd(text,selected[1]);
        remember(true);
        for (String old : new String[]{"h1","h2","h3","h4","h5","h6","codeblock"}) RichText.clear(text,old,start,end);
        if (!type.isEmpty()) {
            RichText.set(text,type,"",start,end,d);
            pendingBlock = type;
        } else {
            pendingBlock = null;
            lineStyle("");
        }
        returnToText();
        queueSave();
    }
    private void lineStyle(String prefix) {
        if (markdownMode) {
            if (prefix.equals("1. ")) markdownPrefix("1. ");
            else if (prefix.equals(RichText.OPEN)) markdownPrefix("- [ ] ");
            else if (prefix.equals(RichText.QUOTE)) markdownPrefix("> ");
            else markdownPrefix("- ");
            return;
        }
        int[] selected = selection();
        Editable text = body.getText();
        int first = lineStart(text,selected[0]), last = lineStart(text,selected[1]);
        edit(() -> {
            ArrayList<Integer> starts = new ArrayList<>();
            for (int position = first; position <= last;) {
                starts.add(position);
                int end = lineEnd(text,position);
                if (end == text.length()) break;
                position = end+1;
            }
            String prior = marker(text.subSequence(first,lineEnd(text,first)).toString());
            boolean remove = !prefix.isEmpty() && prior.equals(prefix);
            int cursorDelta = 0;
            for (int i = starts.size()-1; i >= 0; i--) {
                int start = starts.get(i);
                String old = marker(text.subSequence(start,lineEnd(text,start)).toString());
                String next = remove ? "" : prefix.equals("1. ") ? (i+1) + ". " : prefix;
                text.replace(start,start+old.length(),next);
                cursorDelta += next.length() - old.length();
            }
            body.setSelection(Math.max(first,Math.min(text.length(),selected[1]+cursorDelta)));
            renumberLists(text,first,body.getSelectionEnd());
        });
    }

    private void rule() {
        int[] range = selection();
        if (markdownMode) {
            Editable text=body.getText();
            edit(() -> {
                String lead = range[0] == lineStart(text,range[0]) ? "" : "\n";
                String insertion = lead + "---\n";
                text.replace(range[0],range[1],insertion);
                body.setSelection(range[0] + insertion.length());
            });
            return;
        }
        edit(() -> {
            String lead = range[0] == lineStart(body.getText(),range[0]) ? "" : "\n";
            String insertion = lead + RichText.RULE + "\n";
            body.getText().replace(range[0],range[1],insertion);
            body.setSelection(range[0] + insertion.length());
        });
    }

    private void toggleCheck(int at) {
        edit(() -> body.getText().replace(at,at+1,body.getText().charAt(at)=='☑' ? "☐" : "☑"));
        if (!d.animate()) return;
        Editable text=body.getText();
        CheckFeedback feedback=new CheckFeedback();
        feedback.color=d.muted;
        text.setSpan(feedback,at,at+1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ValueAnimator animator=ValueAnimator.ofArgb(d.muted,d.accent);
        animator.setDuration(155);
        animator.setInterpolator(Design.EASE);
        animator.addUpdateListener(frame -> {
            if (body.getText()==text) {
                feedback.color=(Integer)frame.getAnimatedValue();
                body.invalidate();
            }
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator finished) {
                text.removeSpan(feedback);
            }
        });
        animator.start();
    }

    private static final class CheckFeedback extends CharacterStyle implements UpdateAppearance {
        int color;
        @Override public void updateDrawState(TextPaint paint) { paint.setColor(color); }
    }
    private void edit(Runnable update) {
        remember(true);
        internal = true;
        try { update.run(); decorate(body.getText(),0,body.getText().length()); }
        finally { internal = false; }
        returnToText();
        queueSave();
        host.haptic(body);
    }

    private void refreshSuggestions() {
        if (suggestions == null || body == null) return;
        refreshTools();
        boolean wasVisible=suggestions.getVisibility()==VISIBLE;
        String prefix = keyboard && body.hasFocus() ? tagPrefix() : null;
        suggestions.removeAllViews();
        if (prefix == null) { suggestions.setVisibility(GONE); return; }
        suggestions.setVisibility(VISIBLE);
        if (!wasVisible) d.enter(suggestions,d.dp(5));
        List<String> existing = host.tagSuggestions(prefix);
        if (!existing.isEmpty()) {
            String tag = existing.get(0);
            suggestions.addView(d.action("#"+tag, () -> host.attachTag(note,tag)),new LayoutParams(-2,-2));
        }
        suggestions.addView(d.action(existing.isEmpty() ? t(R.string.ui_add_tag) : t(R.string.ui_all_tags), () -> host.noteTags(note)),
            new LayoutParams(-2,-2));
    }

    String tagPrefix() {
        int at = Math.max(0,body.getSelectionStart());
        String before = body.getText().subSequence(lineStart(body.getText(),at),at).toString();
        Matcher m = HASHTAG.matcher(before);
        return m.find() ? m.group(1) : null;
    }
    void applyTag(String tag) {
        String prefix = tagPrefix();
        if (prefix != null && body.hasFocus()) {
            int end = body.getSelectionStart();
            edit(() -> {
                body.getText().replace(end-prefix.length(),end,tag+" ");
                body.setSelection(end-prefix.length()+tag.length()+1);
            });
        }
    }

    private static boolean restrictSelection(Menu menu) {
        boolean changed=false;
        for (int i=menu.size()-1;i>=0;i--) {
            MenuItem item=menu.getItem(i);
            if (isOutboundEdit(item.getItemId()) ||
                (item.getIntent()!=null && android.content.Intent.ACTION_PROCESS_TEXT.equals(item.getIntent().getAction()))) {
                menu.removeItem(item.getItemId());
                changed=true;
            }
        }
        return changed;
    }

    private static boolean isOutboundEdit(int id) {
        return id==android.R.id.copy || id==android.R.id.cut || id==android.R.id.shareText;
    }

    private class EditorInput extends EditText {
        EditorInput(Context context) { super(context); }
        @Override public boolean onTextContextMenuItem(int id) {
            if (note.protectedNote() && isOutboundEdit(id)) return true;
            return super.onTextContextMenuItem(id);
        }
        @Override public boolean onDragEvent(DragEvent event) {
            if (note.protectedNote()) return false;
            return super.onDragEvent(event);
        }
    }

    private final class BodyEdit extends EditorInput {
        private int tapped = -1;
        private int tableHit, tableRow, tableLine;
        private RichText.Run link;
        private float downX, downY;
        BodyEdit(Context context) { super(context); }
        @Override public InputConnection onCreateInputConnection(EditorInfo info) {
            InputConnection base=super.onCreateInputConnection(info);
            if (base==null || readOnly) return base;
            return new InputConnectionWrapper(base,false) {
                @Override public boolean finishComposingText() {
                    boolean result=super.finishComposingText();
                    checkCommittedHeading();
                    return result;
                }
                @Override public boolean commitText(CharSequence text,int newCursorPosition) {
                    boolean result=super.commitText(text,newCursorPosition);
                    checkCommittedHeading();
                    return result;
                }
            };
        }

        private void checkCommittedHeading() {
            if (internal || getSelectionEnd()<0) return;
            Editable text=getText();
            int line=lineStart(text,getSelectionEnd());
            if (line<text.length() && text.charAt(line)=='#') queueHeading(line);
        }

        @Override protected void onSelectionChanged(int start,int end) {
            super.onSelectionChanged(start,end);
            if (body != null && suggestions != null) {
                post(EditorPane.this::refreshSuggestions);
                if (!internal) keepCaretVisible();
            }
        }
        @Override public boolean onTouchEvent(android.view.MotionEvent event) {
            if (getLayout() == null || body == null) return super.onTouchEvent(event);
            float x = event.getX(), y = event.getY();
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                tapped=-1; link=null; downX=x; downY=y; tableHit=0;
                if (!isFocused() && !readOnly && !reading) {
                    // Without this the first tap scrolls to the previous caret (often the end of the note) before moving the caret.
                    int tapAt=getOffsetForPosition(x,y);
                    if (tapAt>=0) setSelection(tapAt);
                }
                int line = getLayout().getLineForVertical((int) (y-getTotalPaddingTop()+getScrollY()));
                int start = getLayout().getLineStart(line);
                Editable text=getText();
                if (!readOnly && !reading) {
                    NoteTable.TableRowSpan[] rows=text.getSpans(start,getLayout().getLineEnd(line),NoteTable.TableRowSpan.class);
                    if (rows.length>0) {
                        int found=rows[0].hit(x-getTotalPaddingLeft()+getScrollX(),y-getTotalPaddingTop()+getScrollY());
                        if (found!=NoteTable.HIT_NONE) { tableHit=found; tableRow=rows[0].row; tableLine=start; return true; }
                    }
                }
                android.text.Layout layout=getLayout();
                float markerX=(layout.getParagraphDirection(line)>0 ? layout.getLineLeft(line) : layout.getLineRight(line))
                    +getTotalPaddingLeft()-getScrollX();
                if (!readOnly && !reading && start+1<text.length() && (start==0 || text.charAt(start-1)=='\n')
                    && Math.abs(x-markerX)<d.dp(30) && text.charAt(start+1)==' '
                    && (text.charAt(start)=='☐' || text.charAt(start)=='☑')) {
                    tapped=start;
                    return true;
                }
                int offset = getOffsetForPosition(x,y);
                if (!keyboard && offset >= 0 && x >= getLayout().getLineLeft(line) && x <= getLayout().getLineRight(line)) {
                    for (RichText.Run run : getText().getSpans(offset,offset,RichText.Run.class)) {
                        if (run.mark.kind.equals("link") && offset < getText().getSpanEnd(run)) { link = run; return true; }
                    }
                }
            } else if (tapped >= 0 || link != null || tableHit != 0) {
                if (event.getActionMasked() == MotionEvent.ACTION_UP && Math.abs(x-downX)+Math.abs(y-downY) < d.dp(18)) {
                    if (tableHit != 0) {
                        int hit=tableHit, row=tableRow, at=tableLine;
                        tableHit=0;
                        tableTap(at,hit,row);
                        return true;
                    }
                    if (tapped >= 0) {
                        int at=tapped;
                        toggleCheck(at);
                    } else if (link != null) host.openLink(link.mark.value);
                    tapped=-1; link=null;
                    return true;
                }
                if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) { tapped=-1; link=null; tableHit=0; }
                return true;
            }
            return super.onTouchEvent(event);
        }
    }
}
