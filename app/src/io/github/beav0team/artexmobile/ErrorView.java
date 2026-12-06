package io.github.beav0team.artexmobile;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Full-screen connection failure state. */
final class ErrorView extends LinearLayout {

    interface Listener {
        void onRetry();

        void onChangeServer();
    }

    private final TextView hostView;
    private final TextView detailView;

    ErrorView(Context context, Listener listener) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setBackgroundColor(Ui.BG);
        setClickable(true);
        setPadding(Ui.dp(context, 32), Ui.dp(context, 32),
                Ui.dp(context, 32), Ui.dp(context, 32));

        FrameLayout badge = new FrameLayout(context);
        badge.setBackground(Ui.roundedStroke(context, Ui.SURFACE, Ui.BORDER, 38));

        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.ic_cloud_off);
        icon.setImageTintList(ColorStateList.valueOf(Ui.MUTED));
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        badge.addView(icon, new FrameLayout.LayoutParams(Ui.dp(context, 34),
                Ui.dp(context, 34), Gravity.CENTER));
        addView(badge, new LinearLayout.LayoutParams(Ui.dp(context, 76), Ui.dp(context, 76)));

        TextView title = Ui.text(context, context.getString(R.string.error_title),
                21f, Ui.TEXT, true);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = Ui.dp(context, 20);
        addView(title, titleLp);

        hostView = Ui.text(context, "", 13f, Ui.ACCENT, true);
        hostView.setGravity(Gravity.CENTER);
        hostView.setSingleLine(true);
        hostView.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams hostLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hostLp.topMargin = Ui.dp(context, 6);
        addView(hostView, hostLp);

        TextView body = Ui.text(context, context.getString(R.string.error_body),
                13f, Ui.MUTED, false);
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(Ui.dp(context, 3), 1f);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = Ui.dp(context, 14);
        addView(body, bodyLp);

        detailView = Ui.text(context, "", 11.5f, Ui.MUTED, false);
        detailView.setGravity(Gravity.CENTER);
        detailView.setMaxLines(5);
        detailView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        detailLp.topMargin = Ui.dp(context, 8);
        addView(detailView, detailLp);

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(VERTICAL);
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = Ui.dp(context, 26);
        addView(actions, actionsLp);

        TextView retry = Ui.button(context, context.getString(R.string.retry), true);
        retry.setOnClickListener(v -> listener.onRetry());
        actions.addView(retry, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, 50)));

        TextView change = Ui.button(context, context.getString(R.string.change_server), false);
        change.setOnClickListener(v -> listener.onChangeServer());
        LinearLayout.LayoutParams changeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, 50));
        changeLp.topMargin = Ui.dp(context, 10);
        actions.addView(change, changeLp);
    }

    void show(String host, String detail) {
        hostView.setText(host == null ? "" : host);
        detailView.setText(detail == null ? "" : detail);
        detailView.setVisibility(detail == null || detail.isEmpty() ? GONE : VISIBLE);
    }
}
