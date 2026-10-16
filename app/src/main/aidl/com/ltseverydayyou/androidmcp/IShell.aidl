package com.ltseverydayyou.androidmcp;
interface IShell {
    String run(String cmd, int timeout, int limit) = 1;
    void destroy() = 16777114;
}
