package org.olcbox.app.vpn.desktop

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary

/** The calls of a job object; a handle is null, and a call false, where the system refused. */
internal interface JobCalls {
    fun create(): Pointer?
    fun limit(job: Pointer, limits: Memory): Boolean
    fun open(pid: Long): Pointer?
    fun assign(job: Pointer, process: Pointer): Boolean
    fun close(handle: Pointer)
}

private class SystemJobs : JobCalls {
    private interface Kernel32 : StdCallLibrary {
        fun CreateJobObjectW(attributes: Pointer?, name: WString?): Pointer?
        fun SetInformationJobObject(job: Pointer, kind: Int, limits: Pointer, length: Int): Boolean
        fun OpenProcess(access: Int, inherit: Boolean, pid: Int): Pointer?
        fun AssignProcessToJobObject(job: Pointer, process: Pointer): Boolean
        fun CloseHandle(handle: Pointer): Boolean
    }

    private val kernel = Native.load("${WindowsSystem.system32}\\kernel32.dll", Kernel32::class.java)

    // No attributes: the handle is not one a child of this process is given.
    override fun create() = kernel.CreateJobObjectW(null, null)

    /** 9 is JobObjectExtendedLimitInformation. */
    override fun limit(job: Pointer, limits: Memory) =
        kernel.SetInformationJobObject(job, 9, limits, limits.size().toInt())

    /** PROCESS_SET_QUOTA and PROCESS_TERMINATE, which is what a job asks for. */
    override fun open(pid: Long) = kernel.OpenProcess(0x0101, false, pid.toInt())
    override fun assign(job: Pointer, process: Pointer) = kernel.AssignProcessToJobObject(job, process)
    override fun close(handle: Pointer) {
        kernel.CloseHandle(handle)
    }
}

/**
 * Ends a program with this app, whatever ends the app.
 *
 * hev has no input to close and no parent it watches (the engine keeping the
 * adapter ends with its input). Left running by an app that was killed, it would go on holding the default route
 * and send everything to a line that is no longer there: a computer with no
 * network until the app is opened again. The system ends what is in a job when
 * the job's last handle is closed, and this process holds the only one.
 */
internal class WindowsJob(private val addLog: (String) -> Unit, private val system: () -> JobCalls = ::SystemJobs) {
    private var calls: JobCalls? = null
    private var job: Pointer? = null

    /** Puts the program [pid] into the job. A refusal is only said: the tunnel works without it. */
    @Synchronized
    fun endWithApp(pid: Long) {
        runCatching {
            val calls = calls ?: system().also { calls = it }
            val job = job ?: made(calls).also { job = it }
            val process = checkNotNull(calls.open(pid)) { "the program could not be opened" }
            try {
                check(calls.assign(job, process)) { "the program was not taken into the job" }
            } finally {
                calls.close(process)
            }
        }.onFailure { addLog("Windows TUN: the tunnel's program would outlive a crash of the app: ${it.message}") }
    }

    private fun made(calls: JobCalls): Pointer {
        val job = checkNotNull(calls.create()) { "the system gave no job" }
        if (!calls.limit(job, limits())) {
            calls.close(job)
            error("the job's limit was refused")
        }
        return job
    }

    companion object {
        /** JOBOBJECT_EXTENDED_LIMIT_INFORMATION of 64-bit Windows, with JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE alone. */
        fun limits(): Memory = Memory(144).also {
            it.clear()
            it.setInt(16, 0x2000)
        }
    }
}
