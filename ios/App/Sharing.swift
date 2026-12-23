import SwiftUI
import UniformTypeIdentifiers

struct JSONDocument: FileDocument {
    static let readableContentTypes: [UTType] = [.json]
    var data: Data
    init(data: Data) { self.data = data }
    init(configuration: ReadConfiguration) throws { data = configuration.file.regularFileContents ?? Data() }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper { FileWrapper(regularFileWithContents: data) }
}

/// Files are produced only when the share sheet asks for them.
struct SessionCSV: Transferable {
    let session: ScanSession
    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: .commaSeparatedText) { Data(ExportCodec.csv($0.session).utf8) }
            .suggestedFileName { "roomsense_\($0.session.id.prefix(8)).csv" }
    }
}

struct SessionJSON: Transferable {
    let session: ScanSession
    static var transferRepresentation: some TransferRepresentation {
        DataRepresentation(exportedContentType: .json) { try ExportCodec.json($0.session) }
            .suggestedFileName { "roomsense_\($0.session.id.prefix(8)).json" }
    }
}

struct ExportButtons: View {
    let session: ScanSession

    var body: some View {
        HStack {
            ShareLink(item: SessionCSV(session: session), preview: SharePreview("\(session.name) (CSV)")) {
                Label("CSV", systemImage: "square.and.arrow.up").frame(maxWidth: .infinity)
            }
            ShareLink(item: SessionJSON(session: session), preview: SharePreview("\(session.name) (JSON)")) {
                Label("JSON", systemImage: "square.and.arrow.up").frame(maxWidth: .infinity)
            }
        }
        .buttonStyle(.bordered)
    }
}
