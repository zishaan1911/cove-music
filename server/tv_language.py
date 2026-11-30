"""
Guesses a song's language from its tags, title, artist, album and genre.

Order of evidence: the lyrics (their writing system, or which language's common words fill them), then
the writing system of the title/album/artist (Devanagari, Gurmukhi, Hangul...), then the genre (Bollywood,
K-Pop, Reggaeton...), then a non-English language tag, then common words in the title (which separates
romanized Hindi/Punjabi from English), then the album's/artist's majority, and only last an "eng" tag:
downloaders stamp "eng" on nearly everything, so it is the weakest clue. Returns "" when there isn't
enough to go on; apps show that as "Other".
"""
from __future__ import annotations

import re
import unicodedata

ISO = {
    "hin": "Hindi", "hi": "Hindi", "eng": "English", "en": "English", "pan": "Punjabi", "pa": "Punjabi",
    "urd": "Urdu", "ur": "Urdu", "tam": "Tamil", "ta": "Tamil", "tel": "Telugu", "te": "Telugu",
    "kan": "Kannada", "kn": "Kannada", "mal": "Malayalam", "ml": "Malayalam", "mar": "Marathi", "mr": "Marathi",
    "ben": "Bengali", "bn": "Bengali", "guj": "Gujarati", "gu": "Gujarati", "spa": "Spanish", "es": "Spanish",
    "por": "Portuguese", "pt": "Portuguese", "fre": "French", "fra": "French", "fr": "French",
    "ger": "German", "deu": "German", "de": "German", "kor": "Korean", "ko": "Korean", "jpn": "Japanese",
    "ja": "Japanese", "chi": "Chinese", "zho": "Chinese", "zh": "Chinese", "ara": "Arabic", "ar": "Arabic",
    "rus": "Russian", "ru": "Russian", "tur": "Turkish", "tr": "Turkish", "ita": "Italian", "it": "Italian",
}

# Unicode block start/end -> language
SCRIPTS = [
    (0x0900, 0x097F, "Hindi"), (0x0A00, 0x0A7F, "Punjabi"), (0x0A80, 0x0AFF, "Gujarati"),
    (0x0980, 0x09FF, "Bengali"), (0x0B80, 0x0BFF, "Tamil"), (0x0C00, 0x0C7F, "Telugu"),
    (0x0C80, 0x0CFF, "Kannada"), (0x0D00, 0x0D7F, "Malayalam"), (0x0600, 0x06FF, "Arabic"),
    (0xAC00, 0xD7AF, "Korean"), (0x1100, 0x11FF, "Korean"), (0x3040, 0x30FF, "Japanese"),
    (0x4E00, 0x9FFF, "Chinese"), (0x0400, 0x04FF, "Russian"), (0x0E00, 0x0E7F, "Thai"),
    (0x0590, 0x05FF, "Hebrew"), (0x0370, 0x03FF, "Greek"),
]
URDU_LETTERS = set("ٹڈڑںےۓھگچپژک")

GENRES = [
    (r"bollywood|filmi|hindi|ghazal|qawwali|sufi|desi|indian|bhajan|devotional", "Hindi"),
    (r"punjabi|bhangra", "Punjabi"),
    (r"tamil|kollywood", "Tamil"), (r"telugu|tollywood", "Telugu"), (r"kannada|sandalwood", "Kannada"),
    (r"malayalam|mollywood", "Malayalam"), (r"marathi", "Marathi"), (r"bengali|bangla", "Bengali"),
    (r"gujarati|garba", "Gujarati"), (r"urdu", "Urdu"),
    (r"k-?pop|korean", "Korean"), (r"j-?pop|anime|japanese|enka", "Japanese"), (r"c-?pop|mandopop|cantopop", "Chinese"),
    (r"reggaeton|latin|salsa|bachata|cumbia|flamenco|ranchera|spanish", "Spanish"),
    (r"sertanejo|bossa|mpb|samba|forr[oó]|brazil", "Portuguese"), (r"chanson|french", "French"),
    (r"arab|khaleeji|rai\b", "Arabic"), (r"turkish", "Turkish"),
]

HINDI_WORDS = set("""
hai hain tum tu tera teri tere mera meri mere hum ham main mein mai dil pyaar pyar ishq jaan yaar yara yaara
kya nahi nahin hoon hun ho ke ki ka se ko na aaj kal raat din zindagi sajna sajan sanam saiyaan saiyan
mohabbat aankh aankhein ankhiyan baarish barsaat chand chanda tujhe mujhe tujh mujh kaise kahan kabhi
jaana jana aaja aaye aaya gaye gaya rang raja rani dilbar dildaar dilwale khuda rabba rab mahi maahi
soniye sohni jind jaaniya mehboob mehbooba chaiyya tumhe tumse humse hamari tumhari teriyaan pehla pehli
bas bhi phir fir sang saath naina nain kudi munda pind gal gallan tainu mainu sanu tenu ve haaye hai
""".split())
AMBIGUOUS = set("main mai ho na se ke ki ka ko bas fir phir ve ni hai rang raja rani sang saath bhi din kal aaj tu hum ham gal pind jana jaana aaja nain naina chand".split())
HINDI_WORDS -= AMBIGUOUS
PUNJABI_WORDS = set("kudi munda gallan tainu mainu sanu tenu jatt jatti sohneya soniye".split())
ENGLISH_WORDS = set("""
the a an and of to in on for with my your you me i im i'm we our love baby night day heart girl boy
time life world feel feeling like just dont don't cant can't wont never ever always all one go going
come back home down up out over away tonight dance dream dreams fire light rain sun summer song
lost found free wild young old forever alone together without better better stay leave let it be
is are was were what when where who how why this that these those no yes oh yeah hey
""".split())
SPANISH_HINTS = re.compile(r"[ñ¿¡]|\b(amor|corazón|corazon|quiero|bailar|te amo|mi amor|contigo|vida|noche|besame|bésame)\b", re.I)
PORTUGUESE_HINTS = re.compile(r"[ãõç]|\b(saudade|coração|você|voce)\b", re.I)
FRENCH_HINTS = re.compile(r"\b(je|tu es|moi|toi|mon|ma|mes|avec|pour|c'est|j'ai|l'amour|amour)\b", re.I)


WESTERN_GENRES = re.compile(r"\b(pop|rock|hip.?hop|rap|r&b|rnb|soul|edm|electronic|dance|house|techno|trance|country|"
                            r"jazz|blues|indie|alternative|metal|punk|folk|funk|disco|trap|drill|grime|lo.?fi)\b", re.I)


# Common words per language, for telling lyrics apart (each list avoids words the others use a lot).
LYRIC_WORDS = {
    "Hindi": set("""hai hain tum tera teri tere mera meri mere hum dil pyaar pyar ishq jaan yaara kya nahi nahin
        hoon ho ke ki ka se ko aaj raat zindagi sanam mohabbat tujhe mujhe kaise kahan kabhi jaana aaja khuda rabba
        mahi tumhe tumse bhi phir saath naina yeh ye woh wo koi kuch mein main kar karo dekho jab tab abhi sab
        bin aur hota hoga tha thi hua liye""".split()),
    "Punjabi": set("""tainu mainu sanu tenu nu kudi munda gallan jatt jatti sohneya soniye vich di da de te ne
        hun hor kithe tere ki ve laggi""".split()),
    "English": set("""the and you i to me my is it in that of your on be for we love don't can't what all
        just know like when oh baby so but this with now never want got feel""".split()),
    "Spanish": set("que el la los las de y en mi te yo es por con para una lo me se como pero más mas quiero amor".split()),
    "Portuguese": set("não você eu meu minha com para é um uma do da em que vai".split()),
    "French": set("je tu le les et de un une est pas que moi toi mon ma avec pour dans".split()),
    "Korean": set(),
}


def lyrics_language(text: str) -> str:
    """Language of a song's lyrics, or "" if the lyrics don't make it clear."""
    text = re.sub(r"\[[^\]]*\]", " ", text or "")  # LRC timestamps and [ar:] style tags
    letters = [c for c in text if c.isalpha()]
    if len(letters) < 20:
        return ""
    counts: dict[str, int] = {}
    for ch in letters:
        cp = ord(ch)
        for lo, hi, lang in SCRIPTS:
            if lo <= cp <= hi:
                counts[lang] = counts.get(lang, 0) + 1
                break
    if counts:
        lang = max(counts, key=counts.get)
        if counts[lang] >= 0.3 * len(letters):
            if lang == "Arabic" and any(c in URDU_LETTERS for c in text):
                return "Urdu"
            if lang == "Chinese" and any(0x3040 <= ord(c) <= 0x30FF for c in text):
                return "Japanese"
            return lang
    words = re.findall(r"[a-zà-ÿ']+", text.lower())
    if len(words) < 30:
        return ""
    rate = {lang: sum(w in ws for w in words) / len(words) for lang, ws in LYRIC_WORDS.items() if ws}
    desi = rate["Hindi"] + rate["Punjabi"]
    if desi >= 0.08 and desi > rate["English"]:
        return "Punjabi" if rate["Punjabi"] >= 0.04 and rate["Punjabi"] * 2 >= rate["Hindi"] else "Hindi"
    best = max(rate, key=rate.get)
    if best in ("Hindi", "Punjabi"):
        best = max(("English", "Spanish", "Portuguese", "French"), key=rate.get)
    second = max(v for k, v in rate.items() if k != best)
    return best if rate[best] >= 0.08 and rate[best] >= 1.5 * second else ""


def _tokens(text: str) -> list[str]:
    t = unicodedata.normalize("NFKD", text.lower())
    t = "".join(c for c in t if not unicodedata.combining(c))
    return re.findall(r"[a-z']+", t)


def _english(word: str) -> bool:
    if word in ENGLISH_WORDS:
        return True
    for suffix in ("s", "es", "ing", "ed", "in'"):
        if word.endswith(suffix) and word[: -len(suffix)] in ENGLISH_WORDS:
            return True
    return False


def detect(title: str, artist: str = "", album: str = "", genre: str = "", tag: str = "", weak: bool = True,
           lyrics_lang: str = "") -> str:
    if lyrics_lang:
        return lyrics_lang
    tag = (tag or "").strip().lower()
    tag = ISO.get(tag) or (tag.title() if tag.title() in ISO.values() else "")

    # Writing system: title first, then album, then artist.
    for text in (title, album, artist):
        counts: dict[str, int] = {}
        for ch in text or "":
            cp = ord(ch)
            for lo, hi, lang in SCRIPTS:
                if lo <= cp <= hi:
                    counts[lang] = counts.get(lang, 0) + 1
                    break
        if counts:
            lang = max(counts, key=counts.get)
            if lang == "Arabic" and any(c in URDU_LETTERS for c in text):
                return "Urdu"
            if lang == "Chinese" and any(0x3040 <= ord(c) <= 0x30FF for c in text):
                return "Japanese"
            return lang

    g = (genre or "").lower()
    for pattern, lang in GENRES:
        if re.search(pattern, g):
            return lang
    if tag and tag != "English":
        return tag

    joined = " ".join(x for x in (title, album) if x)
    if SPANISH_HINTS.search(joined):
        return "Spanish"
    if PORTUGUESE_HINTS.search(joined):
        return "Portuguese"

    words = _tokens(title) * 2 + _tokens(album)  # the title counts double
    if not words:
        return ""
    hindi = sum(w in HINDI_WORDS for w in words)
    punjabi = sum(w in PUNJABI_WORDS for w in words)
    english = sum(_english(w) for w in words)
    if hindi + punjabi > english and hindi + punjabi >= 2:
        return "Punjabi" if punjabi >= 2 and punjabi * 2 >= hindi else "Hindi"
    if FRENCH_HINTS.search(joined) and english == 0:
        return "French"
    if english >= 2 and english > hindi:
        return "English"
    if weak and hindi == 0 and punjabi == 0 and (tag == "English" or WESTERN_GENRES.search(g)):
        return "English"
    return ""


def label_all(songs: list[dict]) -> None:
    """
    (Re)labels every song's "lang" in a library index, using the whole library for context:
    strong clues first, then album/artist majority, and only then the weak "Western genre → English" hint.
    Songs with "langManual" set are left alone.
    """
    auto = [s for s in songs if not s.get("langManual")]
    for s in auto:
        s["lang"] = detect(s.get("title", ""), s.get("artist", ""), s.get("album", ""), s.get("genre", ""),
                           s.get("langTag", ""), weak=False, lyrics_lang=s.get("lyricsLang", ""))
    fill_gaps(songs)
    for s in auto:
        if not s.get("lang"):
            s["lang"] = detect(s.get("title", ""), s.get("artist", ""), s.get("album", ""), s.get("genre", ""),
                               s.get("langTag", ""), weak=True, lyrics_lang=s.get("lyricsLang", ""))
    fill_gaps(songs)


def fill_gaps(songs: list[dict]) -> None:
    """Songs left unknown take the language most of their album, then their artist, is in."""
    for field in ("album", "artist"):
        votes: dict[str, dict[str, int]] = {}
        for s in songs:
            if s.get("lang"):
                v = votes.setdefault(s.get(field, ""), {})
                v[s["lang"]] = v.get(s["lang"], 0) + 1
        for s in songs:
            if not s.get("lang") and s.get(field) and s.get(field) in votes:
                v = votes[s[field]]
                best = max(v, key=v.get)
                if v[best] * 2 > sum(v.values()):  # clear majority only
                    s["lang"] = best
