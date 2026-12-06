#!/usr/bin/env python3
"""Small dependency-free Ollama benchmark for the production ARM host.

Examples:
  python3 scripts/benchmark_local_ai.py --url http://127.0.0.1:11435 --repeat 3
  python3 scripts/benchmark_local_ai.py --prompt 'Qual e a capital do Brasil?'
  python3 scripts/benchmark_local_ai.py --compare-contexts --repeat 3
"""
import argparse
import json
import statistics
import time
import urllib.request


def call(url, model, prompt, num_ctx, num_predict):
    payload = json.dumps({
        "model": model,
        "stream": False,
        "think": False,
        "keep_alive": "30m",
        "messages": [{"role": "user", "content": prompt}],
        "options": {"num_ctx": num_ctx, "num_predict": num_predict, "temperature": 0.2},
    }).encode()
    request = urllib.request.Request(url.rstrip("/") + "/api/chat", payload,
                                     {"Content-Type": "application/json"})
    started = time.perf_counter()
    with urllib.request.urlopen(request, timeout=360) as response:
        result = json.load(response)
    elapsed_ms = round((time.perf_counter() - started) * 1000)
    return elapsed_ms, result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://127.0.0.1:11435")
    parser.add_argument("--model", default="lfm3:1.7b")
    parser.add_argument("--prompt", default="Oi")
    parser.add_argument("--repeat", type=int, default=3)
    parser.add_argument("--num-ctx", type=int, default=4096)
    parser.add_argument("--compare-contexts", action="store_true",
                        help="run the same prompt with num_ctx=4096 and 8192")
    parser.add_argument("--num-predict", type=int, default=64)
    args = parser.parse_args()
    contexts = [4096, 8192] if args.compare_contexts else [args.num_ctx]
    for context in contexts:
        samples = []
        for index in range(max(1, args.repeat)):
            elapsed, result = call(args.url, args.model, args.prompt, context, args.num_predict)
            samples.append(elapsed)
            print(json.dumps({
                "numCtx": context, "run": index + 1, "elapsedMs": elapsed,
                "loadDurationMs": round(result.get("load_duration", 0) / 1e6),
                "promptEvalDurationMs": round(result.get("prompt_eval_duration", 0) / 1e6),
                "promptEvalCount": result.get("prompt_eval_count"),
                "evalDurationMs": round(result.get("eval_duration", 0) / 1e6),
                "evalCount": result.get("eval_count"),
                "response": result.get("message", {}).get("content", ""),
            }, ensure_ascii=False))
        print(json.dumps({
            "summary": {"numCtx": context, "p50Ms": statistics.median(samples),
                        "p95Ms": max(samples), "runs": len(samples)},
            "note": "p95 usa o máximo quando há menos de 20 amostras; compare frio e aquecido separadamente.",
        }, ensure_ascii=False))


if __name__ == "__main__":
    main()
