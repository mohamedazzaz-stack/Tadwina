package app.polya.notes;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

/**
 * Folders are stored as slash-separated paths ("Work/Projects/2026"), which keeps backups and
 * exports compatible while allowing folders inside folders.
 */
final class FolderPaths {
    static final int MAX_DEPTH=8;
    private FolderPaths() {}

    static String leaf(String path) {
        int index=path.lastIndexOf('/');
        return index<0 ? path : path.substring(index+1);
    }

    static String parent(String path) {
        int index=path.lastIndexOf('/');
        return index<0 ? "" : path.substring(0,index);
    }

    static int depth(String path) {
        int depth=0;
        for (int i=0;i<path.length();i++) if (path.charAt(i)=='/') depth++;
        return depth;
    }

    static boolean isDescendant(String path,String ancestor) {
        return !ancestor.isEmpty() && path.length()>ancestor.length() && path.charAt(ancestor.length())=='/'
            && path.regionMatches(true,0,ancestor,0,ancestor.length());
    }

    /** True for the folder itself and everything below it. */
    static boolean within(String path,String ancestor) {
        return path.equalsIgnoreCase(ancestor) || isDescendant(path,ancestor);
    }

    /** All folders plus the implicit parents of nested ones, so every level can be browsed. */
    static TreeSet<String> expand(Collection<String> names) {
        TreeSet<String> all=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String name:names) {
            String path=name;
            while (!path.isEmpty()) { all.add(path); path=parent(path); }
        }
        return all;
    }

    /** Direct children of a folder ("" lists the top level). */
    static List<String> children(Collection<String> names,String parent) {
        ArrayList<String> result=new ArrayList<>();
        for (String path:expand(names)) if (parent(path).equalsIgnoreCase(parent)) result.add(path);
        return result;
    }

    /** Depth-first order, so each folder is followed by its own subfolders. */
    static List<String> ordered(Collection<String> names) {
        ArrayList<String> result=new ArrayList<>();
        TreeSet<String> all=expand(names);
        walk(all,"",result);
        return result;
    }

    private static void walk(TreeSet<String> all,String parent,List<String> out) {
        for (String path:all) {
            if (!parent(path).equalsIgnoreCase(parent)) continue;
            out.add(path);
            walk(all,path,out);
        }
    }

    /** Normalises "A / B//C" into "A/B/C". Returns "" when the result is unusable. */
    static String clean(String typed) {
        StringBuilder out=new StringBuilder();
        int segments=0;
        for (String part:typed.split("/")) {
            String segment=part.trim();
            if (segment.isEmpty()) continue;
            if (segment.length()>70) return "";
            if (out.length()>0) out.append('/');
            out.append(segment);
            segments++;
        }
        if (segments==0 || segments>MAX_DEPTH+1 || out.length()>200) return "";
        return out.toString();
    }
}
