package app.polya.notes;

/** Extra palettes. active is null for the original light and dark themes. */
final class Themes {
    static final String[][] ALL={
        {"black","Pure Black","000000 0c0c0c f5f5f5 b0b0b0 ffffff 333333"},
        {"gruvbox","Gruvbox Dark","282828 32302f ebdbb2 bdae93 fabd2f 504945"},
        {"nord","Nord Dark","2e3440 3b4252 eceff4 c2cad9 88c0d0 4c566a"},
        {"catppuccin","Catppuccin Mocha","1e1e2e 313244 cdd6f4 a6adc8 cba6f7 45475a"},
        {"dracula","Dracula Dark","282a36 343746 f8f8f2 b9bfd8 bd93f9 44475a"},
        {"tokyo","Tokyo Night Dark","1a1b26 24283b c0caf5 9aa5ce 7aa2f7 414868"},
        {"onedark","One Dark","282c34 31353f d7dae0 9da5b4 61afef 3e4451"},
        {"kanagawa","Kanagawa Dark","1f1f28 2a2a37 dcd7ba a6a69c 7e9cd8 54546d"},
        {"rosepine","Rosé Pine Dark","191724 1f1d2e e0def4 a8a5c0 c4a7e7 403d52"},
        {"monokai","Monokai Pro Dark","2d2a2e 403e41 fcfcfa c1c0c0 ffd866 5b595c"},
        {"sollight","Solarized Light","fdf6e3 eee8d5 073642 586e75 1f6fa8 d3cbb7"},
        {"soldark","Solarized Dark","002b36 073642 eee8d5 93a1a1 2aa198 1d4b57"},
        {"everforest","Everforest Dark","2d353b 343f44 d3c6aa 9da9a0 a7c080 475258"},
        {"ayumirage","Ayu Mirage (Dark)","1f2430 282e3b cccac2 9a9da6 ffcc66 3d4455"},
        {"ayudark","Ayu Dark","0b0e14 11151c bfbdb6 8a9199 e6b450 2a303c"},
        {"nightowl","Night Owl Dark","011627 0b2942 d6deeb 8badc1 82aaff 1d3b53"},
        {"lavender","Lavender Light","f7f6ff ffffff 25243a 77758f 7045f5 eae7f5"},
        {"gruvbox_l","Gruvbox Light","fbf1c7 f2e5bc 3c3836 665c54 9d5d00 d5c4a1"},
        {"nord_l","Nord Light","eceff4 ffffff 2e3440 4c566a 5e81ac d8dee9"},
        {"dracula_l","Dracula Light","f8f8f2 ffffff 282a36 5a5e78 7c4fd0 dcdce4"},
        {"tokyo_l","Tokyo Night Light","e1e2e7 eff0f4 343b59 5a607d 2e62c9 c4c8da"},
        {"kanagawa_l","Kanagawa Light","f2ecbc f7f3d0 434352 696961 4d699b d9d3a5"},
        {"rosepine_l","Rosé Pine Light","faf4ed fffaf3 575279 797593 907aa9 dfdad9"},
        {"monokai_l","Monokai Pro Light","faf4f2 ffffff 29242a 706b6e a36a00 e3dbd9"},
        {"everforest_l","Everforest Light","fdf6e3 f4f0d9 4f5b62 708089 5f7a00 e0dcc7"},
        {"nightowl_l","Night Owl Light","fbfbfb ffffff 403f53 6b6f80 3b61b0 e0e0e0"},
        {"onedark_l","One Light","fafafa ffffff 383a42 696c77 3568d4 e0e0e1"},
        {"catppuccin_l","Catppuccin Latte","eff1f5 ffffff 4c4f69 6c6f85 8839ef ccd0da"},
        {"ayu_l","Ayu Light","fcfcfc ffffff 4b5057 787b80 b35c00 e7e8e9"},
        {"github","GitHub Dark","0d1117 161b22 e6edf3 8b949e 58a6ff 30363d"},
        {"github_l","GitHub Light","ffffff f6f8fa 1f2328 59636e 0969da d1d9e0"},
        {"lavender_d","Lavender Dark","15131f 211e30 eeecfa aaa6c4 a78bfa 38334f"}
    };
    static int[] active;

    /** {background, panel, text, muted, accent, line}, or null. */
    static int[] get(String key) {
        for (String[] theme:ALL) if (theme[0].equals(key)) {
            String[] hex=theme[2].split(" ");
            int[] result=new int[6];
            for (int i=0;i<6;i++) result[i]=0xff000000|Integer.parseInt(hex[i],16);
            return result;
        }
        return null;
    }
    static String name(String key) {
        for (String[] theme:ALL) if (theme[0].equals(key)) return theme[1];
        return null;
    }
    static boolean dark(String key) { int[] p=get(key); return p!=null && ((p[0]>>16)&255)<128; }
    static int mix(int a,int b,float t) {
        int result=0xff000000;
        for (int s=0;s<=16;s+=8) result|=Math.round(((a>>s)&255)*(1-t)+((b>>s)&255)*t)<<s;
        return result;
    }
}
