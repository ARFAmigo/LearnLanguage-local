"""Stage original exercises for review. Does not publish them."""
from learnlang import db, refill
from learnlang.config import get_settings, SERVER_DIR


def examples():
    rows = iter((SERVER_DIR/"seed/extension.txt").read_text().splitlines())
    for line in rows:
        number, title, passage = line.split("|")
        part = int(number)
        questions = []
        for _ in range({2:1, 6:4}.get(part,3)):
            text, *choices, key, note = next(rows).split("|")
            questions.append(dict(text=text, choices=choices, key=key, note=note))
        yield dict(part=part, title=title, passage=passage.replace("~","\n"), questions=questions)


if __name__ == "__main__":
    settings = get_settings()
    conn = db.connect(settings.db_path)
    with conn:
        for item in examples():
            print(item["title"], refill.stage(conn, settings.default_profile, item, "editorial"))
