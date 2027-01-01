import Foundation
import SharedUI
import XrayRust

/// The converter of a list's sets into the files the core reads, called in the
/// app's own process (`ListSetsKeeper` in the shared Kotlin). It needs no core
/// and may use more memory than the extension has: the extension only reads
/// what it wrote.
final class SwiftSetsConverter: NSObject, @unchecked Sendable, IosSetsBridge {

    /// One at a time: two would be two lots of lists in memory.
    private let queue = DispatchQueue(label: "org.proofkit.sets-convert", qos: .utility)

    /// `request` is `xray_sets_convert`'s JSON. Answers once, off the main thread.
    func convert(request: String, callback: IosBridgeCallback) {
        let answer = SetsAnswer(callback: callback)
        queue.async {
            var error: OpaquePointer?
            let bytes = Array(request.utf8)
            let status = bytes.withUnsafeBufferPointer { xray_sets_convert($0.baseAddress, $0.count, &error) }
            var why: String?
            if let error {
                why = xray_error_message(error).map { String(cString: $0) }
                xray_error_free(error)
            }
            answer.callback.onResult(result: IosBridgeResult(success: status == XRAY_STATUS_OK, message: why))
        }
    }
}

private struct SetsAnswer: @unchecked Sendable {
    let callback: IosBridgeCallback
}
