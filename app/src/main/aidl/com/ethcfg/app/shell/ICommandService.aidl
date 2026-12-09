package com.ethcfg.app.shell;

interface ICommandService {
    /**
     * Runs one command with shell identity.
     * Returns "EXIT:<code>" or "TIMEOUT" on the first line, followed by merged output.
     */
    String runCommand(String command, long timeoutMs) = 1;

    /** Transaction id reserved by Shizuku; ends the user service process. */
    void destroy() = 16777114;
}
