#!/usr/bin/env python3
"""Check the demo's search modes and optionally stop and restart its embedding service."""

import argparse
import json
import subprocess
import time
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen


ROOT = Path(__file__).resolve().parents[1]


def fetch(base, path, payload=None):
    data = None if payload is None else json.dumps(payload).encode("utf-8")
    request = Request(base + path, data, {"Content-Type": "application/json"})
    with urlopen(request, timeout=8) as response:
        return json.load(response)


def search(base, mode, text, **fields):
    return fetch(base, "/api/news/search?mode=" + mode, {"text": text, **fields})


def ids(response):
    return [article["id"] for article in response["results"]]


def wait_for(check, description, timeout):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            result = check()
            if result:
                return result
        except (URLError, TimeoutError):
            pass
        time.sleep(2)
    raise AssertionError("Timed out waiting for " + description)


def compose(*args, capture=False):
    process = subprocess.run(
        ["docker", "compose", "-f", str(ROOT / "compose.yml"), *args],
        cwd=ROOT, check=True, timeout=40, text=True, capture_output=capture,
    )
    return process.stdout


def container_post(service, url, payload):
    response = compose(
        "exec", "-T", service, "curl", "-fsS", "-H", "Content-Type: application/json",
        "--data", json.dumps(payload), url, capture=True,
    )
    return json.loads(response)


def seed_vectors_ready():
    # Inspect the local container without publishing OpenSearch to the host.
    count = container_post("opensearch", "http://127.0.0.1:9200/example-news-v1/_count",
                           {"query": {"exists": {"field": "embedding"}}})
    return count["count"] >= 10


def vector_scores(text):
    vector, = container_post("embedding", "http://127.0.0.1:80/embed",
                             {"inputs": [text], "truncate": True, "normalize": True})
    response = container_post("opensearch", "http://127.0.0.1:9200/example-news-v1/_search", {
        "_source": False,
        "size": 5,
        "query": {"knn": {"embedding": {"vector": vector, "k": 5}}},
    })
    return [(hit["_id"], round(hit["_score"], 4)) for hit in response["hits"]["hits"]]


def comparison(base, timeout):
    def ready():
        return fetch(base, "/actuator/health/readiness")["status"] == "UP"

    wait_for(ready, "the first keyword scan", timeout)
    wait_for(seed_vectors_ready, "the ten recent sample embeddings", timeout)

    exact = search(base, "HYBRID", "삼성전자 메모리", requiredTerms=["HBM4"])
    assert exact["mode"] == "bm25" and ids(exact) == [2], exact
    assert exact["results"][0]["title"] == "삼성전자, HBM4 메모리 양산 일정 공개", exact
    nori = search(base, "BM25", "삼성전자 양산")
    assert {2, 3} <= set(ids(nori)), nori
    print("PASS: UTF-8 Korean titles survive indexing, and exact HBM4 excludes HBM4E and expired articles.", flush=True)

    sentence = "미국이 중국에 AI 칩을 못 팔게 하는 조치"
    print("Vector scores before RRF (article ID, OpenSearch score):", vector_scores(sentence), flush=True)
    keyword = search(base, "BM25", sentence)
    hybrid = search(base, "HYBRID", sentence)
    assert keyword["mode"] == "bm25", keyword
    assert hybrid["mode"] == "hybrid", hybrid
    assert 1 not in ids(keyword) and 1 in ids(hybrid), (keyword, hybrid)

    print("PASS: BM25 and real hybrid retrieval differ on the same Korean sentence.", flush=True)
    for response in (keyword, hybrid):
        print(response["mode"], [(item["id"], item["title"]) for item in response["results"]], flush=True)


def fallback_count(base):
    try:
        metric = fetch(base, "/actuator/metrics/news.search.responses?tag=mode:bm25_fallback")
        return metric["measurements"][0]["value"]
    except HTTPError as error:
        if error.code != 404:
            raise
        return 0


def check_fallback(base, timeout):
    text = "삼성전자 메모리 양산"
    keyword = search(base, "BM25", text)
    assert ids(keyword), keyword
    before = fallback_count(base)
    try:
        compose("stop", "embedding")
        fallback = search(base, "HYBRID", text)
        assert fallback["mode"] == "bm25_fallback" and ids(fallback) == ids(keyword), fallback
        assert fallback_count(base) > before
        print("PASS: stopped embeddings leave BM25 results available and increment the fallback metric.", flush=True)
    finally:
        compose("start", "embedding")

    wait_for(lambda: search(base, "HYBRID", text)["mode"] == "hybrid", "hybrid search recovery", timeout)
    print("PASS: hybrid search resumes after the embedding service restarts.", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default="http://127.0.0.1:18081")
    parser.add_argument("--timeout", type=int, default=180)
    parser.add_argument("--check-fallback", action="store_true", help="Stop and restart this demo's embedding container")
    args = parser.parse_args()
    if urlsplit(args.url).hostname not in {"127.0.0.1", "localhost", "::1"}:
        parser.error("Use the loopback URL published by this demo's Compose project.")
    base = args.url.rstrip("/")
    comparison(base, args.timeout)
    if args.check_fallback:
        check_fallback(base, args.timeout)


if __name__ == "__main__":
    main()
