package com.dro.lathe;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import java.util.Locale;

/**
 * Помощник резьбы - главный экран
 * Резьбы одной категории - вертикальный список карточек: обозначение
 * сверху, параметры подписанными колонками ниже. Категории
 * переключаются вкладками или пролистыванием страницы влево/вправо.
 */
public class ThreadHelperActivity extends AppCompatActivity {

    // Порядок страниц: метрическая, дюймовая, трубная
    private static final ThreadDatabase.ThreadCategory[] CATEGORIES = {
            ThreadDatabase.ThreadCategory.METRIC,
            ThreadDatabase.ThreadCategory.INCH,
            ThreadDatabase.ThreadCategory.PIPE
    };

    private ViewPager2 viewPager;
    private Button btnMetric;
    private Button btnInch;
    private Button btnPipe;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_thread_helper);

        // Включить полноэкранный режим
        enableFullscreenMode();

        initViews();
        setupListeners();
    }

    private void initViews() {
        viewPager = findViewById(R.id.view_pager);
        btnMetric = findViewById(R.id.tab_metric);
        btnInch = findViewById(R.id.tab_inch);
        btnPipe = findViewById(R.id.tab_pipe);

        findViewById(R.id.btn_close).setOnClickListener(v -> finish());

        // Все три страницы живут: прокрутка списков не сбрасывается
        // при возврате на соседнюю категорию
        viewPager.setOffscreenPageLimit(CATEGORIES.length - 1);
        viewPager.setAdapter(new CategoryPagerAdapter());
        // Свайп меняет страницу - подсвечиваем соответствующую вкладку
        viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                updateTabs();
            }
        });
        updateTabs(); // подсветить активную вкладку при старте (Метрич. по умолчанию)
    }

    private void setupListeners() {
        // Вкладки переключают страницу, свайп влево/вправо - тоже
        btnMetric.setOnClickListener(v -> viewPager.setCurrentItem(0, true));
        btnInch.setOnClickListener(v -> viewPager.setCurrentItem(1, true));
        btnPipe.setOnClickListener(v -> viewPager.setCurrentItem(2, true));
    }

    private void updateTabs() {
        int position = viewPager.getCurrentItem();
        btnMetric.setSelected(position == 0);
        btnInch.setSelected(position == 1);
        btnPipe.setSelected(position == 2);
    }

    private void openThreadDetail(ThreadDatabase.ThreadInfo thread) {
        // Тип резьбы (наружная/внутренняя) выбирается в самом экране резьбы
        Intent intent = new Intent(this, ThreadDetailActivity.class);
        intent.putExtra(ThreadDetailActivity.EXTRA_THREAD_NAME, thread.name);
        startActivity(intent);
    }

    /**
     * Страница-категория: вертикальный список резьб
     */
    private class PageHolder extends RecyclerView.ViewHolder {
        private final ListView list;

        PageHolder(View itemView) {
            super(itemView);
            list = itemView.findViewById(R.id.page_list);
        }

        void bind(ThreadDatabase.ThreadCategory category) {
            ThreadDatabase.ThreadInfo[] threads = ThreadDatabase.getThreads(category);
            list.setAdapter(new ThreadAdapter(threads));
            // Нажатие на резьбу - переход к расчёту проходов
            list.setOnItemClickListener((parent, view, position, id) -> {
                ThreadDatabase.ThreadInfo thread =
                        (ThreadDatabase.ThreadInfo) parent.getItemAtPosition(position);
                openThreadDetail(thread);
            });
        }
    }

    /**
     * Страницы категорий для пролистывания влево/вправо
     */
    private class CategoryPagerAdapter extends RecyclerView.Adapter<PageHolder> {

        @Override
        public PageHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            View page = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.page_threads, parent, false);
            return new PageHolder(page);
        }

        @Override
        public void onBindViewHolder(PageHolder holder, int position) {
            holder.bind(CATEGORIES[position]);
        }

        @Override
        public int getItemCount() {
            return CATEGORIES.length;
        }
    }

    /**
     * Адаптер карточек резьб одной категории
     */
    private class ThreadAdapter extends ArrayAdapter<ThreadDatabase.ThreadInfo> {

        ThreadAdapter(ThreadDatabase.ThreadInfo[] threads) {
            super(ThreadHelperActivity.this, R.layout.item_thread, threads);
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (convertView == null) {
                convertView = LayoutInflater.from(getContext())
                        .inflate(R.layout.item_thread, parent, false);
            }

            ThreadDatabase.ThreadInfo t = getItem(position);

            TextView tvName = convertView.findViewById(R.id.tv_thread_name);
            TextView tvDiameter = convertView.findViewById(R.id.tv_thread_diameter);
            TextView tvPitch = convertView.findViewById(R.id.tv_thread_pitch);
            TextView tvDepth = convertView.findViewById(R.id.tv_thread_depth);
            TextView tvPasses = convertView.findViewById(R.id.tv_thread_passes);

            // Обозначение дюймовой резьбы уже содержит число ниток
            // («1/2"-13 UNC»), поэтому в колонке шага достаточно мм
            tvName.setText(t.name);
            tvDiameter.setText(String.format(Locale.US, "%.1f", t.majorDiameter));
            tvPitch.setText(String.format(Locale.US, "%.3f", t.pitch));
            tvDepth.setText(String.format(Locale.US, "%.3f", t.threadDepth));
            tvPasses.setText(String.valueOf(calculatePassesCount(t.pitch)));

            return convertView;
        }

        private int calculatePassesCount(double pitch) {
            if (pitch <= 0.5) return 3;
            if (pitch <= 0.7) return 5;
            if (pitch <= 0.8) return 6;
            if (pitch <= 1.0) return 7;
            if (pitch <= 1.25) return 9;
            if (pitch <= 1.5) return 11;
            if (pitch <= 1.75) return 13;
            if (pitch <= 2.0) return 15;
            if (pitch <= 2.5) return 18;
            if (pitch <= 3.0) return 21;
            if (pitch <= 3.5) return 24;
            return 27;
        }
    }

    private void enableFullscreenMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            );
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enableFullscreenMode();
        }
    }
}
