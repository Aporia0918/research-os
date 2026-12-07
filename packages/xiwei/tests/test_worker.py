import time

from xiwei.worker import STUCK, Worker


def test_worker_stops_a_computation_stuck_in_c():
    """3 的一亿次方在 C 层算，线程里抛异常停不下来；子进程直接结束掉，下一次调用照常算。"""
    w = Worker("builtins:pow", limit=1.0)
    try:
        t = time.perf_counter()
        assert w.call(3, 10**8) == STUCK
        assert time.perf_counter() - t < 3
        assert w.call(2, 10) == 1024
    finally:
        w.stop()


def test_worker_runs_the_engine():
    w = Worker()
    try:
        assert '"ok": true' in w.call("read", '{"text": "求极限 lim(x→0) sin(x)/x"}')
    finally:
        w.stop()
