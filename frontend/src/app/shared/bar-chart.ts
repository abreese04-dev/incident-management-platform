import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  afterNextRender,
  computed,
  inject,
  input,
  signal,
} from '@angular/core';

export interface BarSeries {
  name: string;
  values: number[];
  color: string;
}

export interface BarRect {
  x: number;
  y: number;
  w: number;
  h: number;
  color: string;
  tip: string;
}

export interface Tick {
  pos: number;
  label: string;
}

export interface ChartLayout {
  width: number;
  height: number;
  bars: BarRect[];
  /** Value-axis ticks (y for vertical, x for horizontal). */
  valueTicks: Tick[];
  /** Category labels (x for vertical, y for horizontal). */
  categoryTicks: Tick[];
  plot: { x: number; y: number; w: number; h: number };
}

let nextId = 0;

/** Rounds a maximum up to a "nice" axis bound (1, 2, 5 x 10^n). */
export function niceMax(max: number): number {
  if (max <= 0) return 1;
  const exp = Math.pow(10, Math.floor(Math.log10(max)));
  const frac = max / exp;
  const nice = frac <= 1 ? 1 : frac <= 2 ? 2 : frac <= 5 ? 5 : 10;
  return nice * exp;
}

/** Pure layout function (exported for tests). */
export function computeLayout(
  categories: string[],
  series: BarSeries[],
  opts: {
    width: number;
    height: number;
    stacked: boolean;
    horizontal: boolean;
    categoryColors?: string[];
  },
): ChartLayout {
  const n = categories.length;
  const totals = categories.map((_, i) =>
    opts.stacked
      ? series.reduce((s, x) => s + (x.values[i] ?? 0), 0)
      : Math.max(0, ...series.map((x) => x.values[i] ?? 0)),
  );
  const max = niceMax(Math.max(0, ...totals));
  const valueTicks = [0, 0.25, 0.5, 0.75, 1].map((f) => max * f);
  const tickLabel = (v: number) => (Number.isInteger(v) ? String(v) : v.toFixed(1));
  const bars: BarRect[] = [];
  const seriesCount = Math.max(1, series.length);

  const tip = (cat: string, s: BarSeries, v: number) => `${cat}, ${s.name}: ${v}`;

  if (!opts.horizontal) {
    const plot = { x: 36, y: 8, w: Math.max(40, opts.width - 44), h: Math.max(40, opts.height - 40) };
    const band = plot.w / Math.max(1, n);
    const inner = band * 0.78;
    const offset = (band - inner) / 2;
    const barW = opts.stacked ? inner : inner / seriesCount;
    categories.forEach((cat, i) => {
      let stackBase = 0;
      series.forEach((s, si) => {
        const v = s.values[i] ?? 0;
        const h = (v / max) * plot.h;
        const x = plot.x + i * band + offset + (opts.stacked ? 0 : si * barW);
        const y = opts.stacked ? plot.y + plot.h - stackBase - h : plot.y + plot.h - h;
        stackBase += h;
        if (v > 0) {
          bars.push({
            x,
            y,
            w: Math.max(1, barW - (n > 40 ? 0 : 1)),
            h: Math.max(1, h),
            color: opts.categoryColors?.[i] ?? s.color,
            tip: tip(cat, s, v),
          });
        }
      });
    });
    const step = Math.max(1, Math.ceil(46 / band));
    return {
      width: opts.width,
      height: opts.height,
      bars,
      plot,
      valueTicks: valueTicks.map((v) => ({ pos: plot.y + plot.h - (v / max) * plot.h, label: tickLabel(v) })),
      categoryTicks: categories
        .map((c, i) => ({ pos: plot.x + i * band + band / 2, label: c }))
        .filter((_, i) => i % step === 0),
    };
  }

  const rowH = 30;
  const labelW = Math.min(150, Math.max(70, Math.max(0, ...categories.map((c) => c.length)) * 7));
  const height = Math.max(60, n * rowH + 28);
  const plot = { x: labelW, y: 4, w: Math.max(40, opts.width - labelW - 40), h: n * rowH };
  const barH = (rowH * 0.62) / (opts.stacked ? 1 : seriesCount);
  categories.forEach((cat, i) => {
    let stackBase = 0;
    series.forEach((s, si) => {
      const v = s.values[i] ?? 0;
      const w = (v / max) * plot.w;
      const y = plot.y + i * rowH + (rowH - barH * (opts.stacked ? 1 : seriesCount)) / 2 + (opts.stacked ? 0 : si * barH);
      const x = plot.x + stackBase;
      stackBase += w;
      if (v > 0) {
        bars.push({ x, y, w: Math.max(1, w), h: barH, color: opts.categoryColors?.[i] ?? s.color, tip: tip(cat, s, v) });
      }
    });
  });
  return {
    width: opts.width,
    height,
    bars,
    plot,
    valueTicks: valueTicks.map((v) => ({ pos: plot.x + (v / max) * plot.w, label: tickLabel(v) })),
    categoryTicks: categories.map((c, i) => ({ pos: plot.y + i * rowH + rowH / 2, label: c })),
  };
}

/**
 * Hand-written responsive SVG bar chart (no chart library). Supports grouped or
 * stacked series, vertical or horizontal bars. Accessible: role="img" with
 * title/desc, per-bar tooltips, and a visually hidden data table.
 */
@Component({
  selector: 'app-bar-chart',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <figure class="chart">
      @if (series().length > 1) {
        <ul class="legend" aria-label="Legend">
          @for (s of series(); track s.name) {
            <li><span class="swatch" [style.background]="s.color"></span>{{ s.name }}</li>
          }
        </ul>
      }
      <svg
        role="img"
        [attr.viewBox]="'0 0 ' + layout().width + ' ' + layout().height"
        [attr.width]="layout().width"
        [attr.height]="layout().height"
        [attr.aria-labelledby]="id + '-t ' + id + '-d'"
        preserveAspectRatio="xMidYMid meet"
      >
        <title [id]="id + '-t'">{{ title() }}</title>
        <desc [id]="id + '-d'">{{ summary() }}</desc>

        <g class="grid" aria-hidden="true">
          @for (t of layout().valueTicks; track $index) {
            @if (horizontal()) {
              <line [attr.x1]="t.pos" [attr.x2]="t.pos" [attr.y1]="layout().plot.y" [attr.y2]="layout().plot.y + layout().plot.h" />
              <text class="tick" [attr.x]="t.pos" [attr.y]="layout().plot.y + layout().plot.h + 16" text-anchor="middle">{{ t.label }}</text>
            } @else {
              <line [attr.x1]="layout().plot.x" [attr.x2]="layout().plot.x + layout().plot.w" [attr.y1]="t.pos" [attr.y2]="t.pos" />
              <text class="tick" [attr.x]="layout().plot.x - 6" [attr.y]="t.pos + 4" text-anchor="end">{{ t.label }}</text>
            }
          }
        </g>

        <g class="bars">
          @for (b of layout().bars; track $index) {
            <rect class="bar" [attr.x]="b.x" [attr.y]="b.y" [attr.width]="b.w" [attr.height]="b.h" [attr.fill]="b.color" rx="2" [attr.aria-label]="b.tip">
              <title>{{ b.tip }}</title>
            </rect>
          }
        </g>

        <g class="cats" aria-hidden="true">
          @for (c of layout().categoryTicks; track $index) {
            @if (horizontal()) {
              <text class="cat" [attr.x]="layout().plot.x - 8" [attr.y]="c.pos + 4" text-anchor="end">{{ c.label }}</text>
            } @else {
              <text class="cat" [attr.x]="c.pos" [attr.y]="layout().plot.y + layout().plot.h + 16" text-anchor="middle">{{ c.label }}</text>
            }
          }
        </g>
      </svg>

      <table class="sr-only">
        <caption>{{ title() }}</caption>
        <thead>
          <tr>
            <th scope="col">Category</th>
            @for (s of series(); track s.name) {
              <th scope="col">{{ s.name }}</th>
            }
          </tr>
        </thead>
        <tbody>
          @for (c of categories(); track $index; let i = $index) {
            <tr>
              <th scope="row">{{ c }}</th>
              @for (s of series(); track s.name) {
                <td>{{ s.values[i] }}</td>
              }
            </tr>
          }
        </tbody>
      </table>
    </figure>
  `,
  styles: `
    :host { display: block; min-width: 0; }
    .chart { margin: 0; }
    svg { display: block; width: 100%; height: auto; overflow: visible; }
    .grid line { stroke: var(--mat-sys-outline-variant); stroke-width: 1; }
    .tick, .cat { font-size: 11px; fill: var(--mat-sys-on-surface-variant); }
    .bar:hover { opacity: 0.8; }
    .legend { display: flex; flex-wrap: wrap; gap: 4px 16px; list-style: none; margin: 0 0 8px; padding: 0; font: var(--mat-sys-label-medium); }
    .swatch { display: inline-block; width: 10px; height: 10px; border-radius: 2px; margin-right: 6px; }
  `,
})
export class BarChart {
  readonly categories = input.required<string[]>();
  readonly series = input.required<BarSeries[]>();
  readonly title = input.required<string>();
  readonly description = input('');
  readonly stacked = input(false);
  readonly horizontal = input(false);
  /** Vertical charts only. */
  readonly height = input(240);
  /** Per-category colours (single-series charts, e.g. one colour per priority). */
  readonly categoryColors = input<string[] | undefined>(undefined);

  protected readonly id = `bar-chart-${nextId++}`;
  private readonly width = signal(600);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  protected readonly layout = computed(() =>
    computeLayout(this.categories(), this.series(), {
      width: this.width(),
      height: this.height(),
      stacked: this.stacked(),
      horizontal: this.horizontal(),
      categoryColors: this.categoryColors(),
    }),
  );

  protected readonly summary = computed(() => {
    if (this.description()) return this.description();
    const cats = this.categories();
    return this.series()
      .map((s) => `${s.name}: ${cats.map((c, i) => `${c} ${s.values[i] ?? 0}`).join(', ')}`)
      .join('. ');
  });

  constructor() {
    const destroyRef = inject(DestroyRef);
    afterNextRender(() => {
      const el = this.host.nativeElement;
      const measure = () => {
        const w = Math.floor(el.clientWidth);
        if (w > 0) this.width.set(w);
      };
      measure();
      if (typeof ResizeObserver !== 'undefined') {
        const ro = new ResizeObserver(measure);
        ro.observe(el);
        destroyRef.onDestroy(() => ro.disconnect());
      }
    });
  }
}
