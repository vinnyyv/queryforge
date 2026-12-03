#!/usr/bin/env python3
"""
QueryForge evaluation script. Sends each question from a question file to /api/chat (a fresh conversation per
question) and computes these metrics from the returned execution trace (steps):

- First-attempt SQL success: share of questions whose first execute_sql ran without error
  (denominator = questions that ran any SQL)
- Self-corrected SQL success: share of questions that ended with a successful SQL after error retries (same denominator)
- Completion rate: share of questions where the agent converged with an answer (success=true), over all questions
- Chart count, average duration, average SQL attempts
- Answer accuracy: when --expected is given, an answer counts as correct if it contains every expected substring
  (case-insensitive, thousands separators ignored). The expected values in eval/expected-sakila.json were computed
  directly with SQL against the Sakila database.

Results are written to results-*.json next to the question file.

Usage (the application must be running):
    python eval/run_eval.py [--base http://localhost:8080] [--questions eval/questions-sakila.txt]
                            [--expected eval/expected-sakila.json] [--pace 15]

Standard library only, no third-party dependencies.
"""
import argparse
import json
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime
from pathlib import Path

HERE = Path(__file__).parent

# Error codes the server (LlmErrors) marks as retryable: rate limit, overload, timeout, network.
# The runner waits and retries the same question.
RETRYABLE = {"LLM_RATE_LIMITED", "LLM_UNAVAILABLE", "LLM_TIMEOUT", "LLM_NETWORK"}


def load_questions(path: Path) -> list[str]:
    lines = path.read_text(encoding="utf-8").splitlines()
    return [ln.strip() for ln in lines if ln.strip() and not ln.strip().startswith("#")]


def ask(base: str, question: str, timeout: int = 180) -> dict:
    req = urllib.request.Request(
        base + "/api/chat",
        data=json.dumps({"question": question}).encode("utf-8"),
        headers={"Content-Type": "application/json; charset=utf-8"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def evaluate_one(resp: dict) -> dict:
    sql_steps = [s for s in resp.get("steps", [])
                 if s.get("type") == "tool_call" and s.get("name") == "execute_sql"]
    sql_attempts = len(sql_steps)
    first_try_ok = sql_attempts > 0 and not sql_steps[0]["error"]
    healed_ok = any(not s["error"] for s in sql_steps)
    return {
        "success": bool(resp.get("success")),
        "sql_attempts": sql_attempts,
        "first_try_ok": first_try_ok,
        "healed_ok": healed_ok,
        "chart": bool(resp.get("chartOption")),
        "rounds": max((s.get("round", 0) for s in resp.get("steps", [])), default=0),
    }


def run_one(base: str, q: str) -> dict:
    """Runs one question. Network errors, timeouts and unavailable models count as failures, with the server error code recorded."""
    start = time.time()
    try:
        resp = ask(base, q)
        metrics = evaluate_one(resp)
        return {"question": q, **metrics,
                "duration_s": round(time.time() - start, 1),
                "sql": resp.get("sql"), "answer": resp.get("answer")}
    except Exception as e:
        code = "CLIENT_ERROR"
        if isinstance(e, urllib.error.HTTPError):
            # The server returns {code, message, retryable} classified by LlmErrors; keep the code for failure analysis
            try:
                code = json.loads(e.read().decode("utf-8")).get("code", f"HTTP_{e.code}")
            except Exception:
                code = f"HTTP_{e.code}"
        elif isinstance(e, TimeoutError) or "timed out" in str(e):
            code = "CLIENT_TIMEOUT"
        return {"question": q, "success": False, "sql_attempts": 0,
                "first_try_ok": False, "healed_ok": False, "chart": False,
                "rounds": 0, "duration_s": round(time.time() - start, 1),
                "sql": None, "error_code": code, "answer": f"[request failed] {e}"}


def is_correct(answer, needles) -> bool:
    """The answer contains every expected substring (case-insensitive; commas and currency symbols ignored)."""
    text = (answer or "").lower().replace(",", "").replace("$", "")
    return all(n.lower() in text for n in needles)


def summarize(results: list, questions_path: Path) -> None:
    with_sql = [r for r in results if r["sql_attempts"] > 0]
    n, m = len(results), len(with_sql)
    first_ok = sum(r["first_try_ok"] for r in with_sql)
    healed_ok = sum(r["healed_ok"] for r in with_sql)
    done_ok = sum(r["success"] for r in results)
    charts = sum(r["chart"] for r in results)

    print("\n========== Summary ==========")
    print(f"Questions that ran SQL:       {m}/{n}")
    if m:
        print(f"First-attempt SQL success:    {first_ok}/{m} = {first_ok / m:.0%}")
        print(f"Self-corrected SQL success:   {healed_ok}/{m} = {healed_ok / m:.0%}")
    print(f"Completion rate:              {done_ok}/{n} = {done_ok / n:.0%}")
    print(f"Questions with a chart:       {charts}/{n}")
    graded = [r for r in results if "correct" in r]
    if graded:
        ok = sum(r["correct"] for r in graded)
        print(f"Answer accuracy (expected):   {ok}/{len(graded)} = {ok / len(graded):.0%}")
    print(f"Average duration:             {sum(r['duration_s'] for r in results) / n:.1f}s per question")
    avg_attempts = sum(r["sql_attempts"] for r in with_sql) / m if m else 0
    print(f"Average SQL attempts:         {avg_attempts:.2f}")

    out = questions_path.parent / f"results-{datetime.now():%Y%m%d-%H%M%S}.json"
    out.write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\nDetails written to {out}")


def main() -> int:
    parser = argparse.ArgumentParser(description="Run an evaluation question set against a running QueryForge")
    parser.add_argument("--base", default="http://localhost:8080")
    parser.add_argument("--questions", default=str(HERE / "questions-sakila.txt"))
    parser.add_argument("--expected", default=None,
                        help="JSON {question: [substrings]}; an answer counts as correct when it contains all of them")
    parser.add_argument("--rate-limit-wait", type=int, default=60,
                        help="seconds to wait before retrying a question after a retryable model error "
                             "(for example the free tier's per-minute quota)")
    parser.add_argument("--rate-limit-retries", type=int, default=3)
    parser.add_argument("--pace", type=float, default=0,
                        help="minimum seconds between questions (proactive rate limiting for free-tier quotas)")
    args = parser.parse_args()

    questions_path = Path(args.questions)
    questions = load_questions(questions_path)
    print(f"{len(questions)} questions, target {args.base}\n")

    expected = json.loads(Path(args.expected).read_text(encoding="utf-8")) if args.expected else None
    results = []
    for i, q in enumerate(questions, 1):
        if i > 1 and args.pace > 0:
            time.sleep(args.pace)
        for attempt in range(args.rate_limit_retries + 1):
            record = run_one(args.base, q)
            if record.get("error_code") not in RETRYABLE or attempt == args.rate_limit_retries:
                break
            print(f"        Model unavailable ({record['error_code']}), retrying this question in "
                  f"{args.rate_limit_wait}s (attempt {attempt + 1})", flush=True)
            time.sleep(args.rate_limit_wait)
        if expected is not None and q in expected:
            record["correct"] = is_correct(record.get("answer"), expected[q])
        results.append(record)
        flag = "✓" if record["success"] else "✗"
        first = ("first try" if record["first_try_ok"] else
                 "self-corrected" if record["healed_ok"] else
                 "no SQL run" if record["sql_attempts"] == 0 else "SQL failed")
        verdict = "" if "correct" not in record else (" | answer ✓" if record["correct"] else " | answer ✗")
        print(f"[{i:02d}/{len(questions)}] {flag} {first} | SQL×{record['sql_attempts']} "
              f"{record['duration_s']}s{verdict} | {q}", flush=True)

    summarize(results, questions_path)
    return 0


if __name__ == "__main__":
    sys.exit(main())
