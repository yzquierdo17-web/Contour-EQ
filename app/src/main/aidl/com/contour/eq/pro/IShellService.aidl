package com.contour.eq.pro;

// Runs inside Shizuku's shell-level process; used only for one-time setup grants.
interface IShellService {
    void destroy() = 16777114;
    String run(String command) = 1;
}
