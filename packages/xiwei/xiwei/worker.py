"""硬限时：引擎在子进程里算，超过时限就把子进程整个结束掉，下一道题再开一个。

引擎里的 2 秒限时靠往线程里抛异常，碰上 C 层的长计算（GMP 大数、超长多项式）抛不进去；
结束进程什么都能停下。服务端（server.py）用它；手机上同样的事由 App 把引擎放进单独的进程来做。
"""

from __future__ import annotations

import importlib
import json
import multiprocessing as mp
import threading

LIMIT = 30.0  # 正常一次调用最多十来秒（出题 6 秒预算加原题求解），超过 30 秒只可能是卡死了
STUCK = json.dumps({"ok": False, "error": "这道题算得太久，已经停下，先手动处理"}, ensure_ascii=False)


def _serve(entry: str, conn) -> None:
    module, name = entry.split(":")
    fn = getattr(importlib.import_module(module), name)
    while True:
        try:
            args = conn.recv()
        except EOFError:
            return
        conn.send(fn(*args))


class Worker:
    """一次只算一道（SymPy 不是为并发写的）；子进程里的结果缓存在两次调用之间照常留着。"""

    def __init__(self, entry: str = "xiwei.api:call", limit: float = LIMIT):
        self.entry, self.limit = entry, limit
        self._lock = threading.Lock()
        self._proc = self._conn = None

    def call(self, *args):
        with self._lock:
            if self._proc is None or not self._proc.is_alive():
                self._start()
            self._conn.send(args)
            if self._conn.poll(self.limit):
                try:
                    return self._conn.recv()
                except EOFError:  # 子进程自己崩了（内存不够之类）
                    pass
            self.stop()
            return STUCK

    def stop(self) -> None:
        if self._proc is not None:
            self._proc.kill()
            self._proc.join()
            self._conn.close()
        self._proc = self._conn = None

    def _start(self) -> None:
        ctx = mp.get_context("spawn")  # 不 fork：服务端进程里有别的线程，fork 出来的子进程可能带着锁
        self._conn, child = ctx.Pipe()
        self._proc = ctx.Process(target=_serve, args=(self.entry, child), daemon=True)
        self._proc.start()
        child.close()
