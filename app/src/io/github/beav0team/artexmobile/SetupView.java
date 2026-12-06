package io.github.beav0team.artexmobile;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * First-run / change-server screen.
 *
 * A full screen instead of the old dialog: there is room for the address, the
 * explanation and the keyboard, and it can be dismissed without losing the
 * page that is already open behind it.
 */
final class SetupView extends FrameLayout {

    interface Listener {
        void onConnect(String rawAddress);

        void onCancel();
    }

    private final Listener listener;
    private final EditText input;
    private final TextView error;
    private final ImageButton close;
    private final TextView connect;
    private final ScrollView scroll;
    private final LinearLayout column;

    SetupView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        setBackgroundColor(Ui.BG);
        setClickable(true);

        int screen = getResources().getDisplayMetrics().widthPixels;
        int columnWidth = Math.min(screen - Ui.dp(context, 40), Ui.dp(context, 430));

        ScrollView scroll = new ScrollView(context);
        this.scroll = scroll;
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout column = new LinearLayout(context);
        this.column = column;
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        column.setPadding(0, Ui.dp(context, 44), 0, Ui.dp(context, 36));

        FrameLayout.LayoutParams columnLp = new FrameLayout.LayoutParams(columnWidth,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        columnLp.gravity = Gravity.CENTER_HORIZONTAL;
        scroll.addView(column, columnLp);

        TextView logo = Ui.logo(context, 64, 30);
        column.addView(logo, new LinearLayout.LayoutParams(Ui.dp(context, 64),
                Ui.dp(context, 64)));

        TextView eyebrow = Ui.text(context, context.getString(R.string.setup_eyebrow),
                11f, Ui.ACCENT, true);
        eyebrow.setLetterSpacing(0.18f);
        LinearLayout.LayoutParams eyebrowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        eyebrowLp.topMargin = Ui.dp(context, 24);
        column.addView(eyebrow, eyebrowLp);

        TextView title = Ui.text(context, context.getString(R.string.setup_title),
                26f, Ui.TEXT, true);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = Ui.dp(context, 8);
        column.addView(title, titleLp);

        TextView body = Ui.text(context, context.getString(R.string.setup_body),
                14f, Ui.MUTED, false);
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(Ui.dp(context, 4), 1f);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = Ui.dp(context, 10);
        column.addView(body, bodyLp);

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Ui.dp(context, 18), Ui.dp(context, 18),
                Ui.dp(context, 18), Ui.dp(context, 18));
        card.setBackground(Ui.roundedStroke(context, Ui.SURFACE, Ui.BORDER, 20));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = Ui.dp(context, 28);
        column.addView(card, cardLp);

        TextView label = Ui.text(context, context.getString(R.string.server_label),
                10.5f, Ui.MUTED, true);
        label.setLetterSpacing(0.16f);
        card.addView(label);

        input = new EditText(context);
        input.setSingleLine(true);
        input.setTextSize(16f);
        input.setTextColor(Ui.TEXT);
        input.setHintTextColor(Ui.MUTED);
        input.setHint(R.string.server_hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setGravity(Gravity.CENTER_VERTICAL);
        input.setBackground(Ui.inputBackground(context));
        input.setPadding(Ui.dp(context, 14), 0, Ui.dp(context, 14), 0);
        input.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_server, 0, 0, 0);
        input.setCompoundDrawablePadding(Ui.dp(context, 10));
        input.setCompoundDrawableTintList(ColorStateList.valueOf(Ui.MUTED));
        input.setImeOptions(EditorInfo.IME_ACTION_GO);
        input.setSelectAllOnFocus(false);
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, 52));
        inputLp.topMargin = Ui.dp(context, 10);
        card.addView(input, inputLp);

        error = Ui.text(context, "", 12f, Ui.DANGER, false);
        error.setVisibility(GONE);
        error.setLineSpacing(Ui.dp(context, 2), 1f);
        LinearLayout.LayoutParams errorLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        errorLp.topMargin = Ui.dp(context, 8);
        card.addView(error, errorLp);

        connect = Ui.button(context, context.getString(R.string.connect), true);
        connect.setOnClickListener(v -> submit());
        LinearLayout.LayoutParams connectLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, 50));
        connectLp.topMargin = Ui.dp(context, 16);
        card.addView(connect, connectLp);

        TextView help = Ui.text(context, context.getString(R.string.server_help),
                12f, Ui.MUTED, false);
        help.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams helpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        helpLp.topMargin = Ui.dp(context, 14);
        column.addView(help, helpLp);

        TextView footnote = Ui.text(context, context.getString(R.string.setup_footnote),
                12f, Ui.MUTED, false);
        footnote.setGravity(Gravity.CENTER);
        footnote.setLineSpacing(Ui.dp(context, 2), 1f);
        LinearLayout.LayoutParams footnoteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footnoteLp.topMargin = Ui.dp(context, 26);
        column.addView(footnote, footnoteLp);

        close = new ImageButton(context);
        close.setImageResource(R.drawable.ic_close);
        close.setImageTintList(ColorStateList.valueOf(Ui.MUTED));
        close.setContentDescription(context.getString(R.string.close));
        close.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = Ui.dp(context, 11);
        close.setPadding(pad, pad, pad, pad);
        close.setBackground(Ui.circleRipple(context));
        close.setVisibility(GONE);
        close.setOnClickListener(v -> {
            if (listener != null) {
                listener.onCancel();
            }
        });
        FrameLayout.LayoutParams closeLp = new FrameLayout.LayoutParams(Ui.dp(context, 44),
                Ui.dp(context, 44));
        closeLp.gravity = Gravity.TOP | Gravity.END;
        closeLp.topMargin = Ui.dp(context, 6);
        closeLp.rightMargin = Ui.dp(context, 6);
        addView(close, closeLp);

        input.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER;
            if (actionId == EditorInfo.IME_ACTION_GO
                    || actionId == EditorInfo.IME_ACTION_DONE
                    || enter) {
                submit();
                return true;
            }
            return false;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                clearError();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
    }

    void setAllowCancel(boolean allow) {
        close.setVisibility(allow ? VISIBLE : GONE);
    }

    void setUrl(String url) {
        input.setText(url == null ? "" : url);
        input.setSelection(input.getText().length());
        clearError();
    }

    void focusInput(boolean showKeyboard) {
        post(() -> {
            if (!showKeyboard) {
                input.clearFocus();
                hideKeyboard();
                return;
            }
            input.requestFocus();
            InputMethodManager imm = (InputMethodManager) getContext()
                    .getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            }
            scrollToInput();
        });
    }

    void showError(String message) {
        if (message == null || message.isEmpty()) {
            clearError();
            return;
        }
        error.setText(message);
        error.setVisibility(VISIBLE);
        input.requestFocus();
        InputMethodManager imm = (InputMethodManager) getContext()
                .getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        }
        scrollToInput();
    }

    /** Keep the field and the Connect button above the keyboard. */
    private void scrollToInput() {
        postDelayed(() -> {
            Rect rect = new Rect();
            column.offsetDescendantRectToMyCoords(input, rect);
            scroll.smoothScrollTo(0,
                    Math.max(0, rect.top - Ui.dp(getContext(), 22)));
        }, 300);
    }

    private void clearError() {
        error.setText("");
        error.setVisibility(GONE);
    }

    private void submit() {
        String raw = input.getText().toString().trim();
        if (raw.isEmpty()) {
            showError(getContext().getString(R.string.bad_url));
            return;
        }
        hideKeyboard();
        if (listener != null) {
            listener.onConnect(raw);
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getContext()
                .getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        }
        input.clearFocus();
    }
}
