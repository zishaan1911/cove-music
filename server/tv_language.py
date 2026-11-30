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

