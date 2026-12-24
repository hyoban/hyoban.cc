import Foundation
import Testing

@testable import HereKit

// Syncing against a made-up API answered in this process.

/// Answers `GET /v2/rows` for one database: everything from the start, nothing after its revision.
private final class MadeUpAPI: URLProtocol {
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        // A host that never answers, to be called off.
        if request.url!.host()! == "slow.test" { return }
        let url = request.url!
        let database = url.host()!.filter(\.isNumber)
        let query = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        let since = query.first { $0.name == "since" }?.value ?? "0"
        let place = #"{"table":"places","key":"p\#(database)","rev":1,"deletedAt":null,"record":{"name":"P","latitude":1,"longitude":2}}"#
        let body = #"{"revision":1,"database":\#(database),"next":null,"rows":[\#(since == "0" ? place : "")]}"#
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
}

@Test func aCopyOfAnotherDatabaseIsReadAgain() async throws {
    let configuration = URLSessionConfiguration.ephemeral
    configuration.protocolClasses = [MadeUpAPI.self]
    let session = URLSession(configuration: configuration)
    let file = FileManager.default.temporaryDirectory.appendingPathComponent("here-tests-\(UUID().uuidString)/copy.sqlite")
    let copy = try CopyStore(file: file)

    try await copy.sync(with: HereAPI(baseURL: URL(string: "https://db7.test")!, token: "t", session: session))
    #expect(copy.live("places").map(\.key) == ["p7"])
    // At the same revision, but another database: the old rows go and the new ones come.
    try await copy.sync(with: HereAPI(baseURL: URL(string: "https://db8.test")!, token: "t", session: session))
    #expect(copy.live("places").map(\.key) == ["p8"])
    #expect(copy.databaseID() == 8)
}

@MainActor
@Test func aSyncCalledOffHasNotFailedAndLeavesTheNextOneWhole() async throws {
    let configuration = URLSessionConfiguration.ephemeral
    configuration.protocolClasses = [MadeUpAPI.self]
    let session = URLSession(configuration: configuration)
    let store = try HereStore(folder: FileManager.default.temporaryDirectory.appendingPathComponent("here-tests-\(UUID().uuidString)"))

    let slow = Task { await store.sync(with: HereAPI(baseURL: URL(string: "https://slow.test")!, token: "t", session: session)) }
    while store.phase != .syncing { await Task.yield() }
    slow.cancel()
    await slow.value
    #expect(store.phase == .idle)

    await store.sync(with: HereAPI(baseURL: URL(string: "https://db7.test")!, token: "t", session: session))
    #expect(store.places.keys.sorted() == ["p7"])
    // Nothing new: the records aren't read again.
    let version = store.version
    await store.sync(with: HereAPI(baseURL: URL(string: "https://db7.test")!, token: "t", session: session))
    #expect(store.version == version)
}
