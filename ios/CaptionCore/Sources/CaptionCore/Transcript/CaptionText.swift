/// The form in which recognised words are shown.
public enum CaptionText {

    /// Small letters with a capital first one, and single spaces.
    public static func normalise(_ raw: String) -> String {
        JavaText.capitalised(JavaText.words(raw).joined(separator: " ").lowercased(with: JavaText.vietnamese))
    }

    public static func join(_ a: String, _ b: String) -> String {
        JavaText.trim(a + " " + b)
    }

    public static func lastWords(_ text: String, _ n: Int) -> String {
        JavaText.words(text).suffix(n).joined(separator: " ")
    }
}
