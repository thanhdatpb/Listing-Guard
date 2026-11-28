package com.thanhdatpb.listingguard.api.console;

import java.util.ArrayList;
import java.util.List;

/**
 * A line or a column chart as coordinates the template writes into an inline SVG (ADR-065, the component library): no script and no chart library, like the weekly
 * chart of the home page ({@link WeeklyChart}), whose scale it shares. One to three series share the same categories (the days, the weeks); the scale starts at
 * zero. The series are told apart by more than a color: the first is a solid line with round points, the second a dashed one, the third a dotted one, and a column has
 * the series' own fill and outline; the numbers are always in a table under the chart (the fragment {@code components/chart}), which is the text alternative.
 *
 * <p>The model holds no sentence: the title of a point is "category: value", written by {@link #point}, and every other word of the chart is a message of the page.
 */
public record ChartModel(int width, int height, int left, int baseline, long max, List<String> categories, List<Label> labels, List<Tick> ticks,
                         List<Series> series) {

    public static final int WIDTH = 640;
    public static final int HEIGHT = 220;
    static final int LEFT = 44;
    static final int RIGHT = 12;
    static final int TOP = 12;
    static final int BOTTOM = 32;
    /** At most this many series: the shapes that tell them apart run out after three. */
    public static final int MAX_SERIES = 3;

    /** The input: the name of a series and one value for each category. */
    public record Input(String name, List<Long> values) {
    }

    /** A line of the scale: its height and the number it stands for. */
    public record Tick(int y, long value) {
    }

    /** The name of a category, written under the chart at the center of its slot. */
    public record Label(int x, String text) {
    }

    /** A point of a line or the top of a column: where it is and what a pointer says about it. */
    public record Dot(int x, int y, String title) {
    }

    /** A column's rectangle in SVG user units. */
    public record Bar(int x, int y, int width, int height, String title) {
    }

    /** One series drawn: its points joined as the {@code points} of a polyline, its dots and its columns. {@code index} is 0, 1 or 2: the style of the series. */
    public record Series(int index, String name, List<Long> values, String points, List<Dot> dots, List<Bar> bars) {
    }

    /** A line chart: one point for each category, joined. */
    public static ChartModel line(List<String> categories, List<Input> inputs) {
        return build(categories, inputs, false);
    }

    /** A column chart: one column for each category and series, side by side. */
    public static ChartModel columns(List<String> categories, List<Input> inputs) {
        return build(categories, inputs, true);
    }

    private static ChartModel build(List<String> categories, List<Input> inputs, boolean columns) {
        if (inputs.isEmpty() || inputs.size() > MAX_SERIES) {
            throw new IllegalArgumentException("A chart has one to " + MAX_SERIES + " series");
        }
        for (Input input : inputs) {
            if (input.values().size() != categories.size()) {
                throw new IllegalArgumentException("Series " + input.name() + " has " + input.values().size() + " values for " + categories.size() + " categories");
            }
        }
        long max = 0;
        for (Input input : inputs) {
            for (long value : input.values()) {
                max = Math.max(max, value);
            }
        }
        long scale = WeeklyChart.niceCeiling(max);
        int baseline = HEIGHT - BOTTOM;
        int plotHeight = baseline - TOP;
        int plotWidth = WIDTH - LEFT - RIGHT;
        int slot = categories.isEmpty() ? plotWidth : plotWidth / categories.size();
        int groupWidth = Math.max(8 * inputs.size(), (int) Math.round(slot * 0.7));
        int barWidth = Math.max(4, groupWidth / inputs.size());

        List<Label> labels = new ArrayList<>();
        for (int i = 0; i < categories.size(); i++) {
            labels.add(new Label(LEFT + i * slot + slot / 2, categories.get(i)));
        }
        List<Series> drawn = new ArrayList<>();
        for (int s = 0; s < inputs.size(); s++) {
            Input input = inputs.get(s);
            StringBuilder points = new StringBuilder();
            List<Dot> dots = new ArrayList<>();
            List<Bar> bars = new ArrayList<>();
            for (int i = 0; i < categories.size(); i++) {
                long value = input.values().get(i);
                int height = value == 0 ? 0 : Math.max(1, (int) Math.round((double) plotHeight * value / scale));
                String title = point(categories.get(i), value);
                if (columns) {
                    int start = LEFT + i * slot + (slot - groupWidth) / 2 + s * barWidth;
                    bars.add(new Bar(start, baseline - height, Math.max(2, barWidth - 2), height, title));
                } else {
                    int x = LEFT + i * slot + slot / 2;
                    int y = baseline - height;
                    points.append(i == 0 ? "" : " ").append(x).append(',').append(y);
                    dots.add(new Dot(x, y, title));
                }
            }
            drawn.add(new Series(s, input.name(), List.copyOf(input.values()), points.toString(), List.copyOf(dots), List.copyOf(bars)));
        }
        List<Tick> ticks = new ArrayList<>();
        for (int step = 0; step <= 2; step++) {
            ticks.add(new Tick(baseline - (int) Math.round((double) plotHeight * step / 2), scale * step / 2));
        }
        return new ChartModel(WIDTH, HEIGHT, LEFT, baseline, scale, List.copyOf(categories), List.copyOf(labels), List.copyOf(ticks), List.copyOf(drawn));
    }

    /** What a pointer says about a point: the category, a colon and the number. The same on both languages: it holds no word. */
    static String point(String category, long value) {
        return category + ": " + value;
    }

    /** The suffix of the style class of a line or a dot of a series, after the name of the shape: none for the first series, then {@code --b} and {@code --c}. */
    public String style(Series series) {
        return series.index() == 0 ? "" : series.index() == 1 ? "--b" : "--c";
    }

    /** The same for a column: the first series has the brand fill of the home page's chart ({@code --now}), the others the fills {@code --b} and {@code --c}. */
    public String barStyle(Series series) {
        return series.index() == 0 ? "--now" : style(series);
    }
}
