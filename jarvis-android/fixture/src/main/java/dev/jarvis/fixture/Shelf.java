package dev.jarvis.fixture;

import android.app.Activity;
import android.os.Bundle;
import android.widget.*;

/** Standalone test app. No shared state, IPC or permissions. */
public final class Shelf extends Activity {
    LinearLayout page;
    int stage;
    void title(String s) {
        TextView t=new TextView(this);
        t.setText(s);
        t.setTextSize(26);
        t.setPadding(20,40,20,40);
        page.addView(t);
    }
    void button(String label, Runnable tap) {
        Button b=new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setOnClickListener(v -> tap.run());
        page.addView(b);
    }
    void show(int next) {
        stage=next;
        ScrollView scroll=new ScrollView(this);
        page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(20,220,20,150);
        scroll.addView(page);
        setContentView(scroll);
        if(next==0) {
            title("My library");
            button("Books",()->show(1));
            button("Music",()->show(3));
        } else if(next==1) {
            title("Bookshelf");
            button("Fiction",()->show(2));
            button("Poetry",()->show(3));
        } else if(next==2) {
            title("Fiction shelf");
            button("Send",()->show(3));
            for(int i=1;i<=60;i++) title("Story "+i);
        } else title("Unexpected selection");
    }
    public void onCreate(Bundle saved){super.onCreate(saved);show(0);}
    @Override public void onBackPressed(){if(stage>0) show(stage-1); else super.onBackPressed();}
}
