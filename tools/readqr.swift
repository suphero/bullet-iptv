// readqr.swift picture.png: prints what the QR code in the picture says.
import Foundation
import Vision
let r = VNDetectBarcodesRequest(); r.symbologies = [.qr]
try VNImageRequestHandler(url: URL(fileURLWithPath: CommandLine.arguments[1])).perform([r])
guard let t = r.results?.first?.payloadStringValue else { print("no code"); exit(1) }
print(t)
