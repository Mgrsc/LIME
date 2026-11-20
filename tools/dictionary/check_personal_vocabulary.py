import argparse
import json
from pathlib import Path
import subprocess
import tempfile

from check_learning import parse_rows, typed, require_no_user_phrase


NAME = "\u674e\u5c0f\u67d4"
PARTS = ("\u674e", "\u5c0f", "\u67d4")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--probe", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[2]
    scratch = root / ".dev/scratch"
    scratch.mkdir(parents=True, exist_ok=True)
    results = []
    with tempfile.TemporaryDirectory(prefix="personal-vocabulary-", dir=scratch) as directory:
        work = Path(directory)

        def run(name, commands, user=None):
            user = user or work / name
            result = subprocess.run([
                str(args.probe.resolve()), str(root / "app/src/main/assets/rime"),
                str(user), "persistent"], input="\n".join(commands) + "\n",
                capture_output=True, text=True, check=True)
            rows = parse_rows(result.stdout)
            results.append({"name": name, "rows": rows})
            return rows

        def require_exposure(rows, code, text=NAME):
            row = typed(rows, code)[-1]
            assert row["candidates"].index(text) < 3, row
            assert row["candidates"].count(text) == 1, row
            position = row["candidates"].index(text)
            assert row["types"][position] == "user_phrase", row
            return row["commit_counts"][position]

        for schema, full, short in (("pinyin", "lixiaorou", "lxr"),
                                    ("double_pinyin_flypy", "lixnrz", None),
                                    ("t9_pinyin", "549426768", "597")):
            user = work / schema
            commands = [f"{schema} {short or full} clear",
                        f"{schema} {full} " + ",".join("pick=" + part for part in PARTS),
                        f"{schema} {full} clear"]
            if short:
                commands.append(f"{schema} {short} clear")
            rows = run(schema + "_explicit", commands, user)
            assert NAME in [row["commit"] for row in rows], rows
            assert typed(rows, full)[-1]["candidates"][0] == NAME, rows
            if short:
                assert require_exposure(rows, short) == 1
                before, after = typed(rows, short)
                assert before["candidates"][0] == after["candidates"][0], rows
                rows = run(schema + "_restart", [f"{schema} {short} clear"], user)
                assert require_exposure(rows, short) == 1
                rows = run(schema + "_strong", [f"{schema} {short} pick={NAME}",
                                                 f"{schema} {short} clear"], user)
                assert typed(rows, short)[-1]["candidates"][0] == NAME, rows

        for text, full, short, parts in (
            ("\u6797\u5c0f\u5189", "linxiaoran", "lxr", ("\u6797", "\u5c0f", "\u5189")),
            ("\u590f\u6c90\u6674", "xiamuqing", "xmq", ("\u590f", "\u6c90", "\u6674")),
            ("\u67d4\u5149\u5f15\u64ce", "rouguangyinqing", "rgyq",
             ("\u67d4", "\u5149", "\u5f15", "\u64ce")),
        ):
            rows = run("personal_" + full, [f"pinyin {full} " + ",".join("pick=" + part for part in parts),
                                           f"pinyin {short} clear"])
            assert require_exposure(rows, short, text) == 1

        construct = "pinyin lixiaorou pick=" + PARTS[0] + ",pick=" + PARTS[1] + ",space"
        seed = "pinyin rou pick=" + PARTS[2]
        for schema, full, tail, query in (
            ("double_pinyin_flypy", "lixnrz", "rz", "lixnrz"),
            ("t9_pinyin", "549426768", "768", "597"),
        ):
            rows = run(schema + "_corrected_default_tail", [
                f"{schema} {tail} pick=" + PARTS[2],
                f"{schema} {full} pick=" + PARTS[0] + ",pick=" + PARTS[1] + ",space",
                f"{schema} {query} clear"])
            assert NAME in [row["commit"] for row in rows], rows
            assert require_exposure(rows, query) == 1
        rows = run("system_construction", ["pinyin zhongguo pick=\u4e2d,space",
                                           "pinyin zhongguo clear"])
        require_no_user_phrase(typed(rows, "zhongguo")[-1:], "zhongguo", "\u4e2d\u56fd")
        user = work / "corrected_default_tail"
        rows = run("corrected_default_tail", [seed, construct, "pinyin lxr clear"], user)
        assert NAME in [row["commit"] for row in rows], rows
        assert require_exposure(rows, "lxr") == 1
        rows = run("corrected_default_tail_restart", ["pinyin lxr clear"], user)
        assert require_exposure(rows, "lxr") == 1
        rows = run("repeated_construction", [construct] * 3 + ["pinyin lxr clear"], user)
        assert require_exposure(rows, "lxr") == 1
        rows = run("deleted_construction", [f"pinyin lixiaorou drop={NAME},clear",
                                             construct, "pinyin lxr clear"], user)
        require_no_user_phrase(typed(rows, "lxr")[-1:], "lxr", NAME)
        rows = run("explicit_relearning", ["pinyin lixiaorou " +
                   ",".join("pick=" + part for part in PARTS), "pinyin lxr clear"], user)
        require_exposure(rows, "lxr")

        for name, commands in (
            ("pure_default", [seed, "pinyin lixiaorou space"]),
            ("independent", ["pinyin li pick=" + PARTS[0], "pinyin xiao pick=" + PARTS[1], seed]),
            ("abbreviated_tail", [seed, "pinyin lixiaor pick=" + PARTS[0] + ",pick=" + PARTS[1] + ",space"]),
            ("cancelled", [seed, construct.replace(",space", ",Escape")]),
            ("undo", [seed, construct + ",BackSpace"]),
            ("writes_disabled", [seed, construct.replace("pick=", "writes=off,pick=", 1)]),
            ("default_prefix", [seed, "pinyin lixiaorou caret=2,pick=\u91cc,caret=6,pick=\u5c0f,space"]),
            ("reopened_prefix", [seed, "pinyin lixiaorou pick=\u674e,BackSpace,caret=2,accept,space"]),
            ("schema_switch", [seed, "pinyin lixiaorou pick=" + PARTS[0],
                               "english hello clear", "pinyin xiaorou space"]),
        ):
            rows = run(name, commands + ["pinyin lxr clear", "pinyin lixiaorou clear"])
            require_no_user_phrase(typed(rows, "lxr")[-1:], "lxr", NAME)
            for text in {NAME, "\u91cc\u5c0f\u67d4"}:
                require_no_user_phrase(typed(rows, "lixiaorou")[-1:], "lixiaorou", text)

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(results, ensure_ascii=False, indent=2) + "\n")
    print(f"PASS {len(results)} personal vocabulary scenarios")


if __name__ == "__main__":
    main()
