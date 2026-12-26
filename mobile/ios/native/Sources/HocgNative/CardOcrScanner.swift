import AVFoundation
import PhotosUI
import SwiftUI
import UIKit
import Vision

// MARK: - 홀로라이브 OCG 카드 OCR 매처

enum CardOcrMatcher {
    private static let looseCardNumberRegex = try! NSRegularExpression(
        pattern: #"(?<![A-Za-z0-9])[hHnbk]\s*([Bb8][Pp]|[Ss5][Dd]|[Ee][Bb8]|[Bb8][Dd]|[Yy][Ss5]|[Pp][Rr]|[Pp][Cc]|[Yy])\s*([0-9OoQqDdIl|!ZzSsGgBb]{0,2})\s*[-–—−~_=·.\s]\s*([0-9OoQqDdIl|!ZzSsGgBb]{3,4})(?![A-Za-z0-9])"#,
        options: []
    )
    private static let compactCardNumberRegex = try! NSRegularExpression(
        pattern: #"(?<![A-Za-z0-9])[hH]([Bb][Pp]|[Ss][Dd]|[Ee][Bb]|[Bb][Dd]|[Yy][Ss]|[Pp][Rr]|[Pp][Cc]|[Yy])([0-9OoIl]{2})([0-9OoIl]{3})(?![A-Za-z0-9])"#,
        options: []
    )
    private static let pureStatRegex = try! NSRegularExpression(
        pattern: #"^[\d\s/+:.\-()]+$"#,
        options: []
    )
    private static let noiseLines: Set<String> = [
        "hp", "life", "debut", "1st", "2nd", "buzz", "spot", "limited",
        "hololive", "official", "card", "game", "cover", "corp",
        "推しホロメン", "ホロメン", "サポート", "エール", "アイテム", "スタッフ", "イベント", "ツール", "マスコット", "ファン",
        "오시", "홀로멤", "서포트", "옐", "엘", "아이템", "스태프", "이벤트", "툴", "마스코트", "팬",
    ]

    private static func normalizePrefix(_ raw: String) -> String {
        raw.uppercased()
            .replacingOccurrences(of: "8", with: "B")
            .replacingOccurrences(of: "5", with: "S")
    }

    private static func normalizeDigits(_ raw: String) -> String {
        var out = ""
        out.reserveCapacity(raw.count)
        for ch in raw {
            switch ch {
            case "O", "o", "Q", "D": out.append("0")
            case "I", "l", "|", "!": out.append("1")
            case "Z", "z": out.append("2")
            case "S", "s": out.append("5")
            case "G": out.append("6")
            case "B": out.append("8")
            default: out.append(ch)
            }
        }
        return out
    }

    static func extractCardNumberCandidates(from rawText: String) -> [String] {
        let trimmed = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return [] }
        let nsText = trimmed as NSString
        let fullRange = NSRange(location: 0, length: nsText.length)

        var seen = Set<String>()
        var result: [String] = []
        let twoDigitPrefixes: Set<String> = ["BP", "SD", "EB", "BD", "YS", "Y"]

        for match in looseCardNumberRegex.matches(in: trimmed, options: [], range: fullRange) {
            guard match.numberOfRanges >= 4 else { continue }
            let prefix = normalizePrefix(nsText.substring(with: match.range(at: 1)))
            let setDigits = normalizeDigits(nsText.substring(with: match.range(at: 2)))
            let numDigits = normalizeDigits(nsText.substring(with: match.range(at: 3)))
            guard numDigits.allSatisfy(\.isNumber) else { continue }
            guard setDigits.isEmpty || setDigits.allSatisfy(\.isNumber) else { continue }

            if twoDigitPrefixes.contains(prefix) && setDigits.count != 2 { continue }
            if !twoDigitPrefixes.contains(prefix) && !setDigits.isEmpty && setDigits.count != 2 { continue }

            let candidate = "h\(prefix)\(setDigits)-\(numDigits)"
            if seen.insert(candidate).inserted {
                result.append(candidate)
            }
        }

        for match in compactCardNumberRegex.matches(in: trimmed, options: [], range: fullRange) {
            guard match.numberOfRanges >= 4 else { continue }
            let prefix = normalizePrefix(nsText.substring(with: match.range(at: 1)))
            let setDigits = normalizeDigits(nsText.substring(with: match.range(at: 2)))
            let numDigits = normalizeDigits(nsText.substring(with: match.range(at: 3)))
            guard setDigits.allSatisfy(\.isNumber), numDigits.allSatisfy(\.isNumber) else { continue }
            let candidate = "h\(prefix)\(setDigits)-\(numDigits)"
            if seen.insert(candidate).inserted {
                result.append(candidate)
            }
        }

        return result
    }

    static func extractNameCandidates(from rawText: String) -> [String] {
        var seen = Set<String>()
        var out: [String] = []
        let stripSet = CharacterSet(charactersIn: "【】[]「」『』<>|")
        for line in rawText.components(separatedBy: .newlines) {
            let stripped = line.components(separatedBy: stripSet).joined(separator: " ")
            let cleaned = stripped
                .components(separatedBy: .whitespacesAndNewlines)
                .filter { !$0.isEmpty }
                .joined(separator: " ")
            guard cleaned.count >= 2, cleaned.count <= 36 else { continue }
            let range = NSRange(location: 0, length: (cleaned as NSString).length)
            if pureStatRegex.firstMatch(in: cleaned, options: [], range: range) != nil { continue }
            let lower = cleaned.lowercased()
            if noiseLines.contains(lower) { continue }
            if lower.hasPrefix("©") || lower.contains("cover corp") { continue }
            if lower.hasPrefix("hp ") || lower.hasPrefix("life ") { continue }
            if seen.insert(cleaned).inserted {
                out.append(cleaned)
                if out.count >= 12 { break }
            }
        }
        return out
    }

    static func resolveCard(
        rawText: String,
        allowNameFallback: Bool,
        exactLookup: (String) -> [PrintRow],
        suggestLookup: (String) -> [PrintRow]
    ) -> PrintRow? {
        for candidate in extractCardNumberCandidates(from: rawText) {
            let rows = exactLookup(candidate)
            if let exact = rows.first(where: { $0.cardNumber.caseInsensitiveCompare(candidate) == .orderedSame }) ?? rows.first {
                return exact
            }
        }
        guard allowNameFallback else { return nil }

        let nameLines = extractNameCandidates(from: rawText)
        for line in nameLines {
            let exactRows = exactLookup(line)
            if let first = exactRows.first {
                return first
            }
        }
        for line in nameLines where line.count >= 3 {
            let suggested = suggestLookup(line)
            if let hit = suggested.first(where: {
                $0.nameJa.localizedCaseInsensitiveContains(line) || $0.nameKo.localizedCaseInsensitiveContains(line)
            }) {
                return hit
            }
        }
        return nil
    }
}

// MARK: - Vision OCR 유틸리티

private enum VisionTextRecognizer {
    static func recognizeText(
        cgImage: CGImage,
        accurate: Bool,
        orientation: CGImagePropertyOrientation = .up
    ) -> String {
        let request = VNRecognizeTextRequest()
        request.recognitionLevel = accurate ? .accurate : .fast
        request.usesLanguageCorrection = accurate
        request.recognitionLanguages = ["ja-JP", "ko-KR", "en-US"]
        let handler = VNImageRequestHandler(cgImage: cgImage, orientation: orientation, options: [:])
        do {
            try handler.perform([request])
        } catch {
            return ""
        }
        let observations = request.results ?? []
        return observations
            .compactMap { $0.topCandidates(1).first?.string }
            .joined(separator: "\n")
    }

    static func recognizeText(pixelBuffer: CVPixelBuffer, accurate: Bool) -> String {
        let request = VNRecognizeTextRequest()
        request.recognitionLevel = accurate ? .accurate : .fast
        request.usesLanguageCorrection = accurate
        request.recognitionLanguages = ["ja-JP", "ko-KR", "en-US"]
        let handler = VNImageRequestHandler(cvPixelBuffer: pixelBuffer, orientation: .right, options: [:])
        do {
            try handler.perform([request])
        } catch {
            return ""
        }
        let observations = request.results ?? []
        return observations
            .compactMap { $0.topCandidates(1).first?.string }
            .joined(separator: "\n")
    }
}

// MARK: - 실시간 카메라 컨트롤러

private final class CardCameraController: NSObject, ObservableObject, AVCaptureVideoDataOutputSampleBufferDelegate {
    let session = AVCaptureSession()
    @Published var cameraAvailable = false
    @Published var permissionDenied = false
    @Published var torchEnabled = false

    var onFrameText: ((String) -> Void)?
    private let sessionQueue = DispatchQueue(label: "com.smalltyrant.hocgh.ocr.camera")
    private let analysisQueue = DispatchQueue(label: "com.smalltyrant.hocgh.ocr.vision", qos: .userInitiated)
    private var lastAnalysisTime: CFTimeInterval = 0
    private var isAnalyzing = false
    private var isConfigured = false
    private var videoDevice: AVCaptureDevice?

    func start() {
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            configureAndRun()
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                DispatchQueue.main.async {
                    if granted {
                        self?.configureAndRun()
                    } else {
                        self?.permissionDenied = true
                    }
                }
            }
        default:
            DispatchQueue.main.async {
                self.permissionDenied = true
            }
        }
    }

    func stop() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            self.setTorchLocked(false)
            if self.session.isRunning {
                self.session.stopRunning()
            }
        }
    }

    func toggleTorch() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            self.setTorchLocked(!self.torchEnabled)
        }
    }

    private func setTorchLocked(_ on: Bool) {
        guard let device = videoDevice, device.hasTorch else { return }
        do {
            try device.lockForConfiguration()
            device.torchMode = on ? .on : .off
            device.unlockForConfiguration()
            DispatchQueue.main.async {
                self.torchEnabled = on
            }
        } catch {
            // Ignore torch errors on unsupported hardware
        }
    }

    private func configureAndRun() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            if !self.isConfigured {
                self.session.beginConfiguration()
                self.session.sessionPreset = .hd1280x720

                guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back),
                      let input = try? AVCaptureDeviceInput(device: device),
                      self.session.canAddInput(input) else {
                    self.session.commitConfiguration()
                    DispatchQueue.main.async {
                        self.cameraAvailable = false
                    }
                    return
                }
                self.videoDevice = device
                self.session.addInput(input)

                let output = AVCaptureVideoDataOutput()
                output.alwaysDiscardsLateVideoFrames = true
                output.setSampleBufferDelegate(self, queue: self.analysisQueue)
                if self.session.canAddOutput(output) {
                    self.session.addOutput(output)
                }

                self.session.commitConfiguration()
                self.isConfigured = true
            }

            if !self.session.isRunning {
                self.session.startRunning()
            }
            DispatchQueue.main.async {
                self.cameraAvailable = true
                self.permissionDenied = false
            }
        }
    }

    func captureOutput(
        _ output: AVCaptureOutput,
        didOutput sampleBuffer: CMSampleBuffer,
        from connection: AVCaptureConnection
    ) {
        let now = CACurrentMediaTime()
        guard !isAnalyzing, now - lastAnalysisTime >= 0.45 else { return }
        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }

        isAnalyzing = true
        lastAnalysisTime = now
        let text = VisionTextRecognizer.recognizeText(pixelBuffer: pixelBuffer, accurate: false)
        isAnalyzing = false

        if !text.isEmpty {
            DispatchQueue.main.async { [weak self] in
                self?.onFrameText?(text)
            }
        }
    }
}

private struct CameraPreviewRepresentable: UIViewRepresentable {
    let session: AVCaptureSession

    final class PreviewContainerView: UIView {
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
        var previewLayer: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
    }

    func makeUIView(context: Context) -> PreviewContainerView {
        let view = PreviewContainerView()
        view.backgroundColor = .black
        view.previewLayer.session = session
        view.previewLayer.videoGravity = .resizeAspectFill
        return view
    }

    func updateUIView(_ uiView: PreviewContainerView, context: Context) {
        if uiView.previewLayer.session !== session {
            uiView.previewLayer.session = session
        }
    }
}

// MARK: - OCR 스캐너 전체 화면 뷰

struct CardOcrScannerSheet: View {
    let onResolveOcrText: (String, Bool) async -> PrintRow?
    let onCardRecognized: (PrintRow) -> Void
    let onDismiss: () -> Void

    @StateObject private var camera = CardCameraController()
    @State private var selectedPhotoItem: PhotosPickerItem?
    @State private var statusText = "카드를 프레임 안에 맞추면 카드 번호를 자동 인식합니다"
    @State private var lastRawText = ""
    @State private var isProcessing = false
    @State private var didMatch = false

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()

            if camera.cameraAvailable {
                CameraPreviewRepresentable(session: camera.session)
                    .ignoresSafeArea()
            } else {
                VStack(spacing: 14) {
                    Image(systemName: "viewfinder")
                        .font(.system(size: 52, weight: .light))
                        .foregroundColor(.white.opacity(0.85))
                    Text(camera.permissionDenied ? "카메라 권한이 필요합니다" : "카메라를 준비하는 중...")
                        .font(.headline)
                        .foregroundColor(.white)
                    Text("카메라 권한 없이도 아래 '사진 선택'으로 앨범의 카드 이미지를 인식할 수 있습니다.")
                        .font(.caption)
                        .foregroundColor(.white.opacity(0.75))
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 28)
                    if camera.permissionDenied, let settingsURL = URL(string: UIApplication.openSettingsURLString) {
                        Button("설정에서 카메라 허용") {
                            UIApplication.shared.open(settingsURL)
                        }
                        .buttonStyle(.borderedProminent)
                    }
                }
            }

            if camera.cameraAvailable {
                RoundedRectangle(cornerRadius: 22, style: .continuous)
                    .strokeBorder(
                        LinearGradient(
                            colors: [.white.opacity(0.92), Color.cyan.opacity(0.8), .white.opacity(0.55)],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        ),
                        lineWidth: 2
                    )
                    .aspectRatio(63.0 / 88.0, contentMode: .fit)
                    .padding(.horizontal, 44)
                    .overlay(alignment: .bottom) {
                        Text("하단 카드번호(hBP01-001 등)가 잘 보이게 맞춰주세요")
                            .font(.caption2.weight(.semibold))
                            .foregroundColor(.white)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(.black.opacity(0.55), in: Capsule())
                            .padding(.bottom, 14)
                    }
            }

            VStack {
                // 상단 컨트롤 바
                HStack {
                    HStack(spacing: 8) {
                        Image(systemName: "camera.viewfinder")
                        Text("카드 OCR 스캔")
                            .font(.subheadline.weight(.bold))
                    }
                    .foregroundColor(.white)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 9)
                    .background(scannerGlassCapsule)

                    Spacer()

                    if camera.cameraAvailable {
                        Button {
                            camera.toggleTorch()
                        } label: {
                            Image(systemName: camera.torchEnabled ? "bolt.fill" : "bolt.slash.fill")
                                .foregroundColor(camera.torchEnabled ? .yellow : .white)
                                .frame(width: 40, height: 40)
                                .background(scannerGlassCircle)
                        }
                    }

                    Button(action: onDismiss) {
                        Image(systemName: "xmark")
                            .font(.subheadline.weight(.bold))
                            .foregroundColor(.white)
                            .frame(width: 40, height: 40)
                            .background(scannerGlassCircle)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 10)

                Spacer()

                // 하단 상태 및 액션 바
                VStack(spacing: 10) {
                    HStack(spacing: 8) {
                        if isProcessing {
                            ProgressView()
                                .tint(.white)
                                .scaleEffect(0.85)
                        }
                        Text(statusText)
                            .font(.caption.weight(.medium))
                            .foregroundColor(.white)
                            .multilineTextAlignment(.center)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(scannerGlassCapsule)

                    HStack(spacing: 12) {
                        PhotosPicker(selection: $selectedPhotoItem, matching: .images) {
                            HStack(spacing: 6) {
                                Image(systemName: "photo.on.rectangle")
                                Text("사진 선택")
                                    .font(.subheadline.weight(.semibold))
                            }
                            .foregroundColor(.white)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 11)
                            .background(Color.white.opacity(0.18), in: Capsule())
                            .overlay(Capsule().stroke(Color.white.opacity(0.28), lineWidth: 1))
                        }

                        if camera.cameraAvailable {
                            Button {
                                runManualMatch()
                            } label: {
                                HStack(spacing: 6) {
                                    Image(systemName: "text.viewfinder")
                                    Text("지금 인식")
                                        .font(.subheadline.weight(.bold))
                                }
                                .foregroundColor(.white)
                                .padding(.horizontal, 18)
                                .padding(.vertical, 11)
                                .background(Color.accentColor.opacity(0.9), in: Capsule())
                                .overlay(Capsule().stroke(Color.white.opacity(0.35), lineWidth: 1))
                            }
                            .disabled(isProcessing)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 10)
                    .background(scannerGlassCapsule)
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 16)
            }
        }
        .onAppear {
            camera.onFrameText = { rawText in
                guard !didMatch, !isProcessing else { return }
                lastRawText = rawText
                Task {
                    if let matched = await onResolveOcrText(rawText, false), !didMatch {
                        didMatch = true
                        camera.stop()
                        onCardRecognized(matched)
                    }
                }
            }
            camera.start()
        }
        .onDisappear {
            camera.stop()
        }
        .onChange(of: selectedPhotoItem) { newItem in
            guard let newItem else { return }
            recognizePickedPhoto(newItem)
        }
    }

    private var scannerGlassCapsule: some View {
        Capsule()
            .fill(.black.opacity(0.52))
            .overlay(
                Capsule().stroke(
                    LinearGradient(
                        colors: [.white.opacity(0.42), .white.opacity(0.12)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 1
                )
            )
    }

    private var scannerGlassCircle: some View {
        Circle()
            .fill(.black.opacity(0.52))
            .overlay(Circle().stroke(.white.opacity(0.32), lineWidth: 1))
    }

    private func runManualMatch() {
        guard !didMatch, !isProcessing else { return }
        let raw = lastRawText
        guard !raw.isEmpty else {
            statusText = "아직 읽힌 텍스트가 없습니다. 카드를 조금 더 가까이 대어 주세요."
            return
        }
        isProcessing = true
        statusText = "카드 이름/번호로 매칭 중..."
        Task {
            let matched = await onResolveOcrText(raw, true)
            isProcessing = false
            if let matched, !didMatch {
                didMatch = true
                camera.stop()
                onCardRecognized(matched)
            } else {
                statusText = "일치하는 카드를 찾지 못했습니다. 각도를 조정해 다시 시도해 주세요."
            }
        }
    }

    private func recognizePickedPhoto(_ item: PhotosPickerItem) {
        guard !didMatch, !isProcessing else { return }
        isProcessing = true
        statusText = "선택한 이미지에서 카드 인식 중..."
        Task {
            defer {
                selectedPhotoItem = nil
            }
            guard let data = try? await item.loadTransferable(type: Data.self),
                  let image = UIImage(data: data),
                  let cgImage = image.cgImage else {
                isProcessing = false
                statusText = "이미지를 불러오지 못했습니다."
                return
            }
            let orientation = cgImageOrientation(from: image.imageOrientation)
            let rawText = await Task.detached(priority: .userInitiated) {
                VisionTextRecognizer.recognizeText(cgImage: cgImage, accurate: true, orientation: orientation)
            }.value
            lastRawText = rawText
            let matched = await onResolveOcrText(rawText, true)
            isProcessing = false
            if let matched, !didMatch {
                didMatch = true
                camera.stop()
                onCardRecognized(matched)
            } else {
                statusText = "카드를 인식하지 못했습니다. 카드 번호가 선명한 사진을 선택해 주세요."
            }
        }
    }

    private func cgImageOrientation(from uiOrientation: UIImage.Orientation) -> CGImagePropertyOrientation {
        switch uiOrientation {
        case .up: return .up
        case .down: return .down
        case .left: return .left
        case .right: return .right
        case .upMirrored: return .upMirrored
        case .downMirrored: return .downMirrored
        case .leftMirrored: return .leftMirrored
        case .rightMirrored: return .rightMirrored
        @unknown default: return .up
        }
    }
}
