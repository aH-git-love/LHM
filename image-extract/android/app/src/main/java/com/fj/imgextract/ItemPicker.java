package com.fj.imgextract;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 条目选择器: 支持关键字过滤 + 多选 + 全选, 条目多到几万条也不卡。
 *
 * 只做选择, 不关心条目是什么; 选择结果以原始下标返回, 调用方自己映射。
 */
public class ItemPicker {

    public interface OnPick {
        void onPick(List<Integer> indices);
    }

    public static class Item {
        public final int index;       // 原始下标
        public final String label;    // 显示文本
        public final String group;    // 分组标签 (payload / super / zip ...)
        public final long size;
        public final boolean dir;

        public Item(int index, String label, String group, long size, boolean dir) {
            this.index = index;
            this.label = label;
            this.group = group;
            this.size = size;
            this.dir = dir;
        }
    }

    private final Context ctx;
    private final String title;
    private final List<Item> all = new ArrayList<>();
    private final List<Item> shown = new ArrayList<>();
    private final List<Boolean> checked = new ArrayList<>();
    /** Item -> all 下标, 避免 indexOf 的 O(n^2) (70000 条目会卡死)。 */
    private final java.util.IdentityHashMap<Item, Integer> indexOf = new java.util.IdentityHashMap<>();
    private String filter = "";

    public ItemPicker(Context ctx, String title) {
        this.ctx = ctx;
        this.title = title;
    }

    public ItemPicker add(Item it) {
        indexOf.put(it, all.size());
        all.add(it);
        checked.add(false);
        return this;
    }

    public ItemPicker addAll(List<Item> items) {
        for (Item i : items) add(i);
        return this;
    }

    public void show(final OnPick onPick) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (ctx.getResources().getDisplayMetrics().density * 8);
        root.setPadding(pad, pad, pad, pad);

        final EditText search = new EditText(ctx);
        search.setSingleLine(true);
        search.setHint("过滤关键字: boot / payload / .img ...");
        root.addView(search, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 快捷筛选
        LinearLayout chips = new LinearLayout(ctx);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[] quick = {".img", "boot", "payload", "全部"};
        for (final String q : quick) {
            Button b = new Button(ctx);
            b.setText(q);
            b.setTextSize(11);
            b.setPadding(pad, 0, pad, 0);
            b.setOnClickListener(v -> {
                search.setText(q.equals("全部") ? "" : q);
            });
            chips.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(chips);

        final TextView summary = new TextView(ctx);
        summary.setTextSize(12);
        root.addView(summary);

        final ListView list = new ListView(ctx);
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        final ArrayAdapter<String> adapter = new ArrayAdapter<>(ctx, android.R.layout.simple_list_item_multiple_choice);
        list.setAdapter(adapter);
        list.setOnItemClickListener((AdapterView<?> parent, View view, int position, long id) -> {
            if (position < 0 || position >= shown.size()) return;
            Integer real0 = indexOf.get(shown.get(position));
            int real = real0 == null ? -1 : real0;
            if (real >= 0) checked.set(real, list.isItemChecked(position));
            updateSummary(summary);
        });

        final Runnable refresh = () -> {
            shown.clear();
            for (Item it : all) {
                if (filter.isEmpty()
                        || it.label.toLowerCase().contains(filter)
                        || (it.group != null && it.group.toLowerCase().contains(filter))) {
                    shown.add(it);
                }
            }
            adapter.clear();
            List<String> rows = new ArrayList<>();
            for (Item it : shown) {
                String prefix = it.dir ? "  [目录] " : "";
                rows.add(prefix + it.label);
            }
            adapter.addAll(rows);
            for (int i = 0; i < shown.size(); i++) {
                Integer real1 = indexOf.get(shown.get(i));
                int real = real1 == null ? -1 : real1;
                list.setItemChecked(i, real >= 0 && checked.get(real));
            }
            updateSummary(summary);
        };

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) {
                filter = e.toString().trim().toLowerCase();
                refresh.run();
            }
        });

        LinearLayout bottom = new LinearLayout(ctx);
        bottom.setOrientation(LinearLayout.HORIZONTAL);

        Button selAll = new Button(ctx);
        selAll.setText("全选当前");
        selAll.setOnClickListener(v -> {
            for (Item it : shown) {
                Integer r = indexOf.get(it);
                if (r != null && !it.dir) checked.set(r, true);
            }
            refresh.run();
        });
        Button selNone = new Button(ctx);
        selNone.setText("清空");
        selNone.setOnClickListener(v -> {
            for (int i = 0; i < checked.size(); i++) checked.set(i, false);
            refresh.run();
        });
        Button selImg = new Button(ctx);
        selImg.setText("反选");
        selImg.setOnClickListener(v -> {
            for (Item it : shown) {
                Integer r = indexOf.get(it);
                if (r != null && !it.dir) checked.set(r, !checked.get(r));
            }
            refresh.run();
        });
        bottom.addView(selAll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bottom.addView(selNone, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bottom.addView(selImg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(bottom);

        refresh.run();

        new AlertDialog.Builder(ctx)
                .setTitle(title)
                .setView(root)
                .setPositiveButton("提取选中", (d, w) -> {
                    List<Integer> out = new ArrayList<>();
                    for (int i = 0; i < all.size(); i++) {
                        if (checked.get(i) && !all.get(i).dir) out.add(all.get(i).index);
                    }
                    onPick.onPick(out);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void updateSummary(TextView tv) {
        int n = 0;
        long bytes = 0;
        for (int i = 0; i < all.size(); i++) {
            if (checked.get(i)) { n++; bytes += Math.max(0, all.get(i).size); }
        }
        tv.setText("共 " + all.size() + " 项, 当前显示 " + shown.size()
                + ", 已选 " + n + " 项 (" + RangeClient.humanSize(bytes) + ")");
    }
}
