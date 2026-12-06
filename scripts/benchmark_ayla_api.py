#!/usr/bin/env python3
"""Authenticated end-to-end chat benchmark; no third-party dependencies.

Usage:
  python3 scripts/benchmark_ayla_api.py --base-url https://host \
    --token "$AYLA_ACCESS_TOKEN" --conversation-id UUID --repeat 2

The API deliberately returns durable-job timings. Provider token counts remain
in the protected monitoring database; correlate each requestKey/jobId there.
"""
import argparse
import json
import statistics
import time
import urllib.error
import urllib.request
import uuid


def request(url, token, method="GET", body=None, headers=None):
    merged={"Authorization": "Bearer " + token, "Accept": "application/json", **(headers or {})}
    payload=None if body is None else json.dumps(body).encode()
    if payload is not None: merged["Content-Type"]="application/json"
    req=urllib.request.Request(url, payload, headers=merged, method=method)
    with urllib.request.urlopen(req, timeout=360) as response:
        raw=response.read()
        return response.status, json.loads(raw) if raw else None


def run(base, token, conversation, message):
    key="bench-"+uuid.uuid4().hex
    started=time.perf_counter()
    status, job=request(base.rstrip("/")+"/api/v1/chat", token, "POST",
                        {"message":message,"conversationId":conversation},
                        {"Prefer":"respond-async","Idempotency-Key":key})
    if status not in (200,202): raise RuntimeError(f"POST /chat returned {status}")
    if job.get("status")=="COMPLETED": result=job
    else:
        job_id=job.get("id")
        if not job_id: raise RuntimeError("API did not return a durable job")
        while True:
            time.sleep(1)
            _, result=request(base.rstrip("/")+"/api/v1/chat/jobs/"+job_id,token)
            if result.get("status") not in ("QUEUED","RUNNING"): break
    elapsed=round((time.perf_counter()-started)*1000)
    return {"message":message,"requestKey":key,"jobId":result.get("id"),
            "status":result.get("status"),"elapsedMs":elapsed,
            "response":(result.get("result") or {}).get("response",result.get("message",""))}


def main():
    p=argparse.ArgumentParser();p.add_argument("--base-url",required=True)
    p.add_argument("--token",required=True);p.add_argument("--conversation-id",required=True)
    p.add_argument("--repeat",type=int,default=1)
    p.add_argument("--message",action="append",default=None)
    a=p.parse_args(); rows=[]
    messages=a.message or ["Oi","Qual é a capital do Brasil?","Quanto eu gastei mês passado?"]
    for message in messages:
        for _ in range(max(1,a.repeat)):
            try: rows.append(run(a.base_url,a.token,a.conversation_id,message))
            except (urllib.error.URLError,RuntimeError) as error: rows.append({"message":message,"error":str(error)})
    for row in rows: print(json.dumps(row,ensure_ascii=False))
    values=[r["elapsedMs"] for r in rows if "elapsedMs" in r]
    if values: print(json.dumps({"summary":{"p50Ms":statistics.median(values),"p95Ms":max(values),"samples":len(values)},"correlate":"requestKey/jobId with monitoring provider_inference_events"}))


if __name__=="__main__": main()
