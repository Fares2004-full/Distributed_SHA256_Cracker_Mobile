import csv
import sys
from pathlib import Path
import matplotlib.pyplot as plt


def load_results(csv_path: Path):
    seq_row = None
    par_rows = []

    with csv_path.open("r", encoding="utf-8") as f:
        reader = csv.DictReader(f)
        for row in reader:
            item = {
                "mode": row["mode"],
                "threads": int(row["threads"]),
                "hashes": int(row["hashes"]),
                "time_sec": float(row["time_sec"]),
                "m_hashes_per_sec": float(row["m_hashes_per_sec"]),
                "speedup": float(row["speedup"]),
                "efficiency_pct": float(row["efficiency_pct"]),
            }
            if item["mode"] == "sequential":
                seq_row = item
            else:
                par_rows.append(item)

    par_rows.sort(key=lambda r: r["threads"])
    return seq_row, par_rows


def plot_throughput(ax, seq_row, par_rows):
    threads = [r["threads"] for r in par_rows]
    rates = [r["m_hashes_per_sec"] for r in par_rows]

    bars = ax.bar([str(t) for t in threads], rates, color="#2563eb", alpha=0.88, width=0.55, label="ParallelCracker")
    if seq_row:
        ax.axhline(
            seq_row["m_hashes_per_sec"],
            color="#dc2626",
            linestyle="--",
            linewidth=1.5,
            label=f"Sequential Baseline ({seq_row['m_hashes_per_sec']:.1f} M H/s)",
        )

    for bar, val in zip(bars, rates):
        ax.text(
            bar.get_x() + bar.get_width() / 2,
            val + max(rates) * 0.02,
            f"{val:.1f}",
            ha="center",
            va="bottom",
            fontsize=9,
            fontweight="bold",
        )

    ax.set_title("Throughput vs. Threads", fontsize=12, fontweight="bold")
    ax.set_xlabel("Thread Count (p)")
    ax.set_ylabel("Throughput (M H/s)")
    ax.set_ylim(0, max(rates) * 1.18)
    ax.grid(axis="y", linestyle=":", alpha=0.6)
    ax.legend(fontsize=8)


def plot_speedup(ax, par_rows):
    threads = [r["threads"] for r in par_rows]
    speedups = [r["speedup"] for r in par_rows]

    ax.plot(threads, threads, linestyle="--", color="#9ca3af", linewidth=1.5, label="Ideal Linear (S = p)")
    ax.plot(threads, speedups, marker="o", color="#16a34a", linewidth=2.2, markersize=7, label="Measured Speedup")

    for t, s in zip(threads, speedups):
        ax.annotate(
            f"{s:.2f}x",
            (t, s),
            textcoords="offset points",
            xytext=(0, 8),
            ha="center",
            fontsize=9,
            fontweight="bold",
        )

    ax.set_title("Speedup vs. Ideal Linear", fontsize=12, fontweight="bold")
    ax.set_xlabel("Thread Count (p)")
    ax.set_ylabel("Speedup (S = T_seq / T_p)")
    ax.set_xticks(threads)
    ax.set_ylim(0, max(max(threads), max(speedups)) * 1.12)
    ax.grid(True, linestyle=":", alpha=0.6)
    ax.legend(fontsize=8)


def plot_efficiency(ax, par_rows):
    threads = [r["threads"] for r in par_rows]
    eff = [r["efficiency_pct"] for r in par_rows]

    ax.axhline(100.0, linestyle="--", color="#9ca3af", linewidth=1.5, label="Ideal (100%)")
    ax.plot(threads, eff, marker="s", color="#ea580c", linewidth=2.2, markersize=7, label="Parallel Efficiency")

    for t, e in zip(threads, eff):
        ax.annotate(
            f"{e:.1f}%",
            (t, e),
            textcoords="offset points",
            xytext=(0, 8),
            ha="center",
            fontsize=9,
            fontweight="bold",
        )

    ax.set_title("Parallel Efficiency", fontsize=12, fontweight="bold")
    ax.set_xlabel("Thread Count (p)")
    ax.set_ylabel("Efficiency (%)")
    ax.set_xticks(threads)
    ax.set_ylim(0, max(115, max(eff) * 1.15))
    ax.grid(True, linestyle=":", alpha=0.6)
    ax.legend(fontsize=8)


def main():
    csv_path = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("benchmark_results.csv")
    if not csv_path.exists():
        print(f"Error: CSV file not found at {csv_path.resolve()}")
        sys.exit(1)

    seq_row, par_rows = load_results(csv_path)
    out_dir = Path("charts")
    out_dir.mkdir(exist_ok=True)

    # 1) Combined 3-panel dashboard (great for slides/reports)
    fig, axes = plt.subplots(1, 3, figsize=(16, 4.8), dpi=300)
    plot_throughput(axes[0], seq_row, par_rows)
    plot_speedup(axes[1], par_rows)
    plot_efficiency(axes[2], par_rows)
    fig.suptitle("ENG-06: Distributed SHA-256 Cracker — Multi-Thread Scaling Benchmark", fontsize=14, fontweight="bold")
    fig.tight_layout(rect=[0, 0, 1, 0.94])
    combined_path = out_dir / "benchmark_summary.png"
    fig.savefig(combined_path, dpi=300)
    plt.close(fig)

    # 2) Individual high-res charts (great for academic reports)
    for name, fn, args in [
        ("throughput.png", plot_throughput, (seq_row, par_rows)),
        ("speedup.png", plot_speedup, (par_rows,)),
        ("efficiency.png", plot_efficiency, (par_rows,)),
    ]:
        fig, ax = plt.subplots(figsize=(6.5, 4.5), dpi=300)
        fn(ax, *args)
        fig.tight_layout()
        fig.savefig(out_dir / name, dpi=300)
        plt.close(fig)

    print(f"Charts saved successfully in: {out_dir.resolve()}")


if __name__ == "__main__":
    main()