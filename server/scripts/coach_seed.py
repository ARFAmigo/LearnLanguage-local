"""Reviewed minimal pairs for the offline practice queue. Run once after backup."""
import random
from learnlang import db, repo
from learnlang.config import get_settings
from learnlang.dictionary import Dictionary

# Correct form first, followed by distractors. Present each skill in multiple contexts.
BANK = [
("被動語態", "主詞是接受動作的事物，助動詞後用 be 加過去分詞。", [
("All expense claims must be ____ by a manager.", "approved approve approving approves"),
("The new coffee machine will be ____ by a technician on Friday.", "installed install installs installing"),
("Each package should be ____ by a clerk before shipment.", "weighed weighs weigh weighing"),
("All visitors must be ____ by a staff member.", "accompanied accompany accompanies accompanying"),
("The lobby will be ____ by a local contractor in May.", "renovated renovate renovates renovating")]),
("動詞原形", "主動句中，情態助動詞後面接原形動詞。", [
("The hotel can ____ a taxi for you.", "arrange arranging arranged arranges"),
("Our office will ____ the revised schedule tomorrow.", "publish published publishes publishing"),
("You should ____ your receipts for tax purposes.", "keep kept keeps keeping"),
("The engineer might ____ the software tonight.", "update updates updated updating"),
("Each applicant must ____ two references.", "provide provides provided providing")]),
("副詞", "空格修飾動作或形容詞，需要副詞。", [
("Please read the instructions ____ before you sign.", "carefully careful care carefulness"),
("The receptionist greeted us ____ when we arrived.", "warmly warm warmth warmer"),
("The flight attendant explained the procedure ____.", "clearly clarity clear clears"),
("The accountant checked each entry ____.", "individually individual individuals individuality"),
("The new booking system is ____ efficient.", "highly high height higher")]),
("連接詞", "空格後是完整子句，介系詞片語後面通常接名詞或動名詞。", [
("____ the roads were icy, all the buses arrived on time.", "Although|Despite|In spite of|Because of"),
("The concert was canceled ____ the lead singer was ill.", "because|because of|due to|despite"),
("____ the ticket was expensive, the theater was full.", "Although|Despite|Due to|In spite of"),
("We hired more drivers ____ demand had doubled.", "because|owing to|because of|despite"),
("____ the store was crowded, checkout took only a minute.", "Although|Despite|Because of|In spite of")]),
("所有格", "空格後有名詞，這裡需要能放在名詞前面的所有格。", [
("Employees must display ____ badges at the entrance.", "their them theirs themselves"),
("Please enter ____ password to continue.", "your yours you yourself"),
("We have moved ____ headquarters to Taipei.", "our ours us ourselves"),
("Ms. Lin will present ____ findings on Monday.", "her hers she herself"),
("Mr. Green has canceled ____ reservation.", "his him he himself")]),
("時間介系詞", "特定鐘點用 at，星期幾用 on，月份用 in。", [
("The workshop begins ____ 9:30 sharp.", "at in on during"),
("The office is closed ____ Sundays.", "on at in between"),
("The annual festival takes place ____ October.", "in on at between"),
("The last train departs ____ midnight.", "at on in during"),
("The gym offers free classes ____ Fridays.", "on in at between")]),
]

def items():
    rng = random.Random(650)
    for i in range(5):
        for k, (skill, rule, rows) in enumerate(BANK):
            stem, words = rows[i]
            forms = words.split("|") if "|" in words else words.split()
            correct = forms[0]
            rng.shuffle(forms)
            opts = [dict(text=w, error_type="none" if w == correct else "grammar",
                         reason_zh="" if w == correct else f"此處不能用 {w}。{rule}") for w in forms]
            q = dict(qtype="form_cloze", stem=stem, answer="ABCD"[forms.index(correct)], options=opts,
                     explanation_zh=f"{rule} 本句填入 {correct}。")
            yield dict(slug=f"coach-650-{k}-{i}", genre="part5", title=skill, passage="", core_word=None,
                       questions=[q])

if __name__ == "__main__":
    s = get_settings()
    conn = db.connect(s.db_path)
    d = Dictionary(s.dict_en_path)
    with conn:
        print("新增", sum(repo.insert_pack(conn, d, s.default_profile, "en", p) for p in items()))
