// ocr.swift <png> <regex>: the middle of the first text that matches, as fractions of the picture; without a regex, every text.
import Foundation
import Vision
let url = URL(fileURLWithPath: CommandLine.arguments[1])
let want = CommandLine.arguments.count > 2 ? CommandLine.arguments[2] : nil
let request = VNRecognizeTextRequest()
request.recognitionLevel = .accurate
request.usesLanguageCorrection = false
try! VNImageRequestHandler(url: url).perform([request])
for found in request.results ?? [] {
    guard let text = found.topCandidates(1).first?.string else { continue }
    let box = found.boundingBox
    if let want {
        if text.range(of: want, options: [.regularExpression, .caseInsensitive]) != nil {
            print(box.midX, 1 - box.midY); exit(0)
        }
    } else { print(String(format: "%.3f %.3f", box.midX, 1 - box.midY), text) }
}
exit(want == nil ? 0 : 1)
