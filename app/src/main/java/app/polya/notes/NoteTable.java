package app.polya.notes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Tables live in the note body as Markdown pipe rows, so storage, backup and encryption are unchanged. */
final class NoteTable {
    private static boolean isRow(String line) { String s=line.trim(); return s.length()>1 && s.startsWith("|") && s.endsWith("|"); }

    /** Returns {start,end} of the table around the cursor, or null. */
    static int[] find(String text,int cursor) {
        int at=0,start=-1,end=-1;
        for (String line:text.split("\n",-1)) {
            int stop=at+line.length();
            if (isRow(line)) { if (start<0) start=at; end=stop; }
            else {
                if (start>=0 && cursor>=start && cursor<=end) break;
                start=-1;
            }
            at=stop+1;
        }
        return start>=0 && cursor>=start && cursor<=end ? new int[]{start,end} : null;
    }

    static List<List<String>> empty(int rows,int cols) {
        List<List<String>> result=new ArrayList<>();
        for (int r=0;r<rows;r++) result.add(new ArrayList<>(Collections.nCopies(cols,"")));
        return result;
    }

    static List<List<String>> parse(String block) {
        List<List<String>> result=new ArrayList<>();
        int width=1;
        for (String line:block.split("\n")) {
            String s=line.trim();
            if (result.size()==1 && s.matches("[|:\\- ]+") && s.contains("---")) continue;
            List<String> row=new ArrayList<>();
            StringBuilder cell=new StringBuilder();
            for (int i=1;i<s.length();i++) {
                char c=s.charAt(i);
                if (c=='\\' && i+1<s.length() && s.charAt(i+1)=='|') { cell.append('|'); i++; }
                else if (c=='|') { row.add(cell.toString().trim()); cell.setLength(0); }
                else cell.append(c);
            }
            width=Math.max(width,row.size());
            result.add(row);
        }
        for (List<String> row:result) while (row.size()<width) row.add("");
        return result;
    }

    static String write(List<List<String>> cells) {
        StringBuilder out=new StringBuilder();
        for (int r=0;r<cells.size();r++) {
            if (r>0) out.append('\n');
            out.append('|');
            for (String cell:cells.get(r)) out.append(' ').append(cell.replace('\n',' ').replace("|","\\|")).append(" |");
            if (r==0) {
                out.append("\n|");
                for (int c=0;c<cells.get(0).size();c++) out.append(" --- |");
            }
        }
        return out.toString();
    }
}
