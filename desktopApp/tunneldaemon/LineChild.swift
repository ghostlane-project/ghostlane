// A line's own program, run for the app that asks: as the user the app runs
// as, in the group the kill switch's block lets out.
//
// A room's engine binds every socket it gathers its ways through to the
// address of the interface that carries the internet, and this system routes
// what is bound that way by the address, past any tunnel's routes: it leaves
// on the physical interface, in the engine's own name. Under the block that is
// refused like anything else there. Seen on a Mac with a room joined behind
// the block: every STUN and TURN request from those sockets timed out, a
// carrier with a way over TCP was joined by that and one with UDP alone
// (VK Calls) not at all.
//
// The packet filter cannot be told which program a packet is from, only whose
// socket it left by. So the engine is given the tunnel's group, which only
// root can give: the daemon runs it for the app, and gives up being root on
// the way (GroupExec). The app reads what it says from a file of its own, and
// ends it as it ends any process of its user.
//
// Run this way the engine is the one a session without the switch runs: it
// joins its room before there is a tunnel, by the interface it would use
// anyway, and nothing it sends passes through the tun on its way out.
//
// The program is not run from where the app keeps it, which its user can
// write: the group is for this team's engine and not for whatever lies there.
// It is copied into a directory of root's that everybody can read, checked
// where it then lies, and run from there. Only a file that is its asker's own
// is copied: the daemon reads as root, and the copy is for everybody to read.
import Foundation

final class LineChild {
    static let directory = URL(
        fileURLWithPath: "/Library/Application Support/org.olcbox.app.lines",
        isDirectory: true
    )

    private let isTrusted: (URL, [String]) -> Bool
    private var process: Process?
    /// Held open for the child's whole life: a real engine reads stdin to its
    /// end and treats EOF as the stop that is asked for (HostProcess in the
    /// app). The null device would end it before it ever served a line.
    private var stdin: Pipe?
    /// A write to the child gave up half way, so the next one ends that line first.
    private var torn = false
    private var said: [String] = []
    private let lock = NSLock()

    init(isTrusted: @escaping (URL, [String]) -> Bool = PeerAuthority.isTrusted(at:as:)) {
        self.isTrusted = isTrusted
    }

    var pid: Int32? { locked { process?.isRunning == true ? process?.processIdentifier : nil } }

    /// What the step said when it could not become the program.
    var lastWords: String { locked { said.suffix(4).joined(separator: "; ") } }

    /// Runs a copy of [program] as [user], with what it prints appended to
    /// [output]; [step] is the daemon's own copy that takes it there. Returns
    /// where the copy lies: the name a tun knows the line's program by.
    func start(program: String, arguments: [String], output: String, user: uid_t, step: URL) throws -> String {
        stop()
        guard user != 0 else { throw DaemonError.message("a line is run as the user who asks, and root does not ask") }
        guard program.hasPrefix("/"), output.hasPrefix("/") else {
            throw DaemonError.message("a line's program and its output are named by their full paths")
        }
        let name = URL(fileURLWithPath: program).lastPathComponent
        let plain = !name.isEmpty && !name.hasPrefix(".") && name.unicodeScalars.allSatisfy {
            $0.isASCII && (CharacterSet.alphanumerics.contains($0) || "._-".unicodeScalars.contains($0))
        }
        guard plain else { throw DaemonError.message("a line's program has a plain file name") }

        let target = try install(program, as: name, askedBy: user)

        let task = Process()
        task.executableURL = step
        task.arguments = [
            GroupExec.flag, String(TrafficHold.group),
            GroupExec.userFlag, String(user),
            GroupExec.outputFlag, output,
            target.path,
        ] + arguments
        // Nothing of root's: the step adds the user's own home and name.
        task.environment = [
            "PATH": "/usr/bin:/bin:/usr/sbin:/sbin",
            "NO_PROXY": "127.0.0.1,localhost",
            "no_proxy": "127.0.0.1,localhost",
        ]
        task.currentDirectoryURL = URL(fileURLWithPath: "/")
        let input = Pipe()
        task.standardInput = input
        let pipe = Pipe()
        task.standardOutput = pipe
        task.standardError = pipe
        pipe.fileHandleForReading.readabilityHandler = { [weak self] handle in
            let data = handle.availableData
            // Closed by the step once the program's output is the app's file.
            guard !data.isEmpty else { handle.readabilityHandler = nil; return }
            guard let self, let text = String(data: data, encoding: .utf8) else { return }
            self.locked {
                self.said.append(contentsOf: text.split(separator: "\n").map { String($0.prefix(200)) })
                if self.said.count > 20 { self.said.removeFirst(self.said.count - 20) }
            }
        }
        task.terminationHandler = { [weak self] ended in
            self?.locked {
                guard self?.process === ended else { return }
                self?.process = nil
                if let held = self?.stdin {
                    held.fileHandleForWriting.closeFile()
                    self?.stdin = nil
                }
            }
        }
        locked {
            said = []
            torn = false
        }
        try task.run()
        locked {
            process = task
            // Only now: a failed run must not leave a pipe with a dead writer.
            stdin = input
        }
        return target.path
    }

    /// The longest line [say] hands on, in bytes, its break not counted.
    static let longestLine = 4096

    /// Why [text] is not one line to hand on, or nil when it is.
    static func refusal(of text: String) -> String? {
        if text.isEmpty { return "there is nothing to say to the line" }
        if text.utf8.count > longestLine { return "a line's input is at most \(longestLine) bytes" }
        if text.utf8.contains(where: { $0 == 10 || $0 == 13 }) { return "a line's input is one line" }
        return nil
    }

    /// Writes [text] and a line break to the stdin of the program [pid], which
    /// must be the one that runs: a command meant for the line before is not
    /// for this one. It waits a second at most, because every other request
    /// waits behind this one.
    func say(_ text: String, to pid: Int32) throws {
        if let why = Self.refusal(of: text) { throw DaemonError.message(why) }
        try locked {
            guard let process, process.isRunning, process.processIdentifier == pid, let stdin else {
                throw DaemonError.message("that line's program is not running")
            }
            let end = stdin.fileHandleForWriting.fileDescriptor
            _ = fcntl(end, F_SETFL, fcntl(end, F_GETFL) | O_NONBLOCK)
            let bytes = Array(((torn ? "\n" : "") + text + "\n").utf8)
            var written = 0
            let deadline = Date().addingTimeInterval(1)
            while written < bytes.count {
                let step = bytes.withUnsafeBytes { write(end, $0.baseAddress! + written, bytes.count - written) }
                if step > 0 {
                    written += step
                } else if step < 0 && (errno == EAGAIN || errno == EINTR) && Date() < deadline {
                    usleep(10_000)
                } else {
                    if written > 0 { torn = true }
                    throw DaemonError.message("the line's program did not take the line")
                }
            }
            torn = false
        }
    }

    func stop() {
        let running: Process? = locked {
            defer { process = nil }
            return process?.isRunning == true ? process : nil
        }
        guard let task = running else { return }
        // Closing the pipe is the stop a real engine expects: it prints its
        // `ended` line and goes within two seconds. A term and a kill are
        // still there for a line that does not honour it (the stand-in).
        let input: Pipe? = locked {
            defer { stdin = nil }
            return stdin
        }
        input?.fileHandleForWriting.closeFile()
        let deadline = Date().addingTimeInterval(3)
        while task.isRunning && Date() < deadline { usleep(100_000) }
        if task.isRunning { task.terminate() }
        let termDeadline = Date().addingTimeInterval(1)
        while task.isRunning && Date() < termDeadline { usleep(100_000) }
        if task.isRunning { kill(task.processIdentifier, SIGKILL) }
    }

    /// Copies the program into root's directory and only then asks whose it
    /// is. Written by this process from its first byte, as root's and nobody
    /// else's to change: the directory can be read by everybody, so a copy
    /// that was its user's for a moment could be held open and rewritten after
    /// the check. A link is not followed, on either side.
    private func install(_ program: String, as name: String, askedBy user: uid_t) throws -> URL {
        let everybodyReads: [FileAttributeKey: Any] = [
            .posixPermissions: 0o755, .ownerAccountID: 0, .groupOwnerAccountID: 0,
        ]
        try FileManager.default.createDirectory(
            at: Self.directory, withIntermediateDirectories: true, attributes: everybodyReads
        )
        try FileManager.default.setAttributes(everybodyReads, ofItemAtPath: Self.directory.path)

        let input = open(program, O_RDONLY | O_NOFOLLOW)
        guard input >= 0 else { throw DaemonError.message("no line's program at \(program)") }
        defer { close(input) }
        var info = stat()
        guard fstat(input, &info) == 0, (info.st_mode & S_IFMT) == S_IFREG else {
            throw DaemonError.message("\(program) is not a file")
        }
        guard info.st_uid == user else {
            throw DaemonError.message("\(program) is not a file of the user who asks")
        }

        let target = Self.directory.appendingPathComponent(name)
        unlink(target.path)
        let output = open(target.path, O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW, 0o700)
        guard output >= 0 else {
            throw DaemonError.message("cannot write \(target.path): \(String(cString: strerror(errno)))")
        }
        var copied = false
        defer {
            close(output)
            if !copied { unlink(target.path) }
        }
        var buffer = [UInt8](repeating: 0, count: 1 << 16)
        while true {
            let count = read(input, &buffer, buffer.count)
            if count == 0 { break }
            guard count > 0 else { throw DaemonError.message("reading \(program): \(String(cString: strerror(errno)))") }
            var written = 0
            while written < count {
                let step = buffer.withUnsafeBytes { write(output, $0.baseAddress! + written, count - written) }
                guard step > 0 else {
                    throw DaemonError.message("writing \(target.path): \(String(cString: strerror(errno)))")
                }
                written += step
            }
        }
        guard fchown(output, 0, 0) == 0 else {
            throw DaemonError.message("cannot make \(target.path) root's")
        }
        guard isTrusted(target, PeerAuthority.lineIdentifiers) else {
            throw DaemonError.message("\(name) is not signed by this team as a line's program")
        }
        // Root's alone until here; now everybody's to read and to run.
        guard fchmod(output, 0o755) == 0 else {
            throw DaemonError.message("cannot let \(target.path) be run")
        }
        copied = true
        return target
    }

    private func locked<T>(_ body: () throws -> T) rethrows -> T {
        lock.lock()
        defer { lock.unlock() }
        return try body()
    }
}
