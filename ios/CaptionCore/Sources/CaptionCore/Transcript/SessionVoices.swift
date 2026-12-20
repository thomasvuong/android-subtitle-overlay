/// Recognises people across sessions. Every file gets the voices heard in it beside its text.
public protocol SessionVoices: AnyObject {

    /// Names of the running session by speaker, also of remembered people; may change.
    func recognised() -> [Int: String]

    /// Every number of the running session that means somebody.
    func numbers() -> Set<Int>

    /// Keeps the voices of these new lines (line key to turn) beside the text.
    func save(_ id: String, turnOfLine: [Int64: Int]) throws

    /// The user gave `numbers` one name (or took it away).
    ///
    /// - Parameter savedLines: speaker per line key; nil for the running session
    /// - Returns: true when the voice will be recognised next time
    func named(_ id: String, savedLines: [Int64: Int]?, numbers: [Int],
               before: [Int: String], after: [Int: String]) throws -> Bool

    /// Turns of the running session belong to this speaker.
    ///
    /// - Parameter byHand: the user said so about each of them
    func assigned(_ turns: [Int], to speaker: Int, byHand: Bool)

    /// Lines went from one speaker to another: learns the named ones among the two anew.
    ///
    /// - Returns: true when the voice of `to` will be recognised next time
    func corrected(_ id: String, savedLines: [Int64: Int]?, from: Int, to: Int,
                   names: [Int: String]) throws -> Bool

    /// Keys of the lines of `from` that sound more like the people `to`.
    func similar(_ id: String, lines: [TranscriptStore.Line], from: Set<Int>,
                 to: Set<Int>) throws -> Set<Int64>

    func finished(_ id: String, names: [Int: String]) throws
}
