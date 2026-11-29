package io.github.samaliyan.voxa;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Edits the text of a transcript (corrections, names …). Paragraphs are separated by an empty line. */
public final class EditActivity extends Activity {
    private Ui ui;
    private long id;
    private EditText field;
    private String original = "";
    private Transcript t;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this);
        ui.applyWindow(this);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        id = getIntent().getLongExtra(TranscriptActivity.EXTRA_ID, -1);

        LinearLayout root = ui.column();
        LinearLayout h = ui.header(this, "ویرایش متن");
        h.getChildAt(0).setOnClickListener(v -> back());
        TextView save = ui.button("ذخیره", Ui.PRIMARY, R.drawable.ic_check);
        save.setOnClickListener(v -> save());
        h.addView(save, ui.lp(Ui.WRAP, ui.dp(42)));
        root.addView(h);

        field = new EditText(this);
        field.setTypeface(Ui.regular());
        field.setTextSize(17);
        field.setTextColor(ui.text);
        field.setLineSpacing(0, 1.5f);
        field.setGravity(Gravity.TOP | Gravity.START);
        field.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setBackground(ui.round(ui.surface, 18));
        field.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
        field.setEnabled(false);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(Ui.MATCH, 0, 1f);
        fp.setMargins(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(16));
        root.addView(field, fp);
        setContentView(root);

        new Thread(() -> {
            Transcript x = Store.load(this, id);
            runOnUiThread(() -> {
                if (x == null) {
                    finish();
                    return;
                }
                t = x;
                original = x.edited != null ? x.edited : Formats.text(Paragraphs.build(x.segments), false);
                field.setText(original);
                field.setEnabled(true);
            });
        }).start();
    }

    private boolean changed() {
        return t != null && !field.getText().toString().equals(original);
    }

    private void save() {
        if (t == null) return;
        final String s = field.getText().toString().trim();
        new Thread(() -> {
            Transcript x = Store.load(this, id);
            if (x != null) {
                String generated = Formats.text(Paragraphs.build(x.segments), false);
                x.edited = s.equals(generated.trim()) ? null : s;
                Store.save(this, x);
            }
            runOnUiThread(() -> {
                ui.toast("ذخیره شد");
                setResult(RESULT_OK);
                finish();
            });
        }).start();
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        back();
    }

    private void back() {
        if (!changed()) {
            finish();
            return;
        }
        ui.show(ui.dialog().setTitle("تغییرات ذخیره شود؟")
                .setPositiveButton("ذخیره", (d, w) -> save())
                .setNegativeButton("کنار گذاشتن", (d, w) -> finish())
                .setNeutralButton("ادامهٔ ویرایش", null));
    }
}
