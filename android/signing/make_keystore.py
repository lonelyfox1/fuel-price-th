"""สร้าง key สำหรับเซ็นแอพจากรหัสลับ (passphrase) แบบได้ผลเดิมทุกครั้ง

รหัสลับเดิม -> key และใบรับรองเดิมเป๊ะ  ทำให้ทุกเวอร์ชันที่ build บน GitHub
เซ็นด้วย key เดียวกัน และติดตั้งทับกันได้ โดยไม่ต้องเก็บไฟล์ key ไว้ที่ไหนเลย

รหัสลับอยู่ใน GitHub secret ชื่อ SIGNING_SEED (เจ้าของ repo ตั้งเอง)
ความปลอดภัยของ key = ความยาก-เดาของรหัสลับ ควรยาวอย่างน้อย 20 ตัวอักษร

ใช้: SIGNING_SEED=... python3 make_keystore.py OUT.p12
พิมพ์ลายนิ้วมือ SHA-256 ของใบรับรองออกมา ไว้ตรวจว่า key ไม่เปลี่ยน
"""

import datetime
import hashlib
import hmac
import os
import sys

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding, rsa
from cryptography.hazmat.primitives.serialization import pkcs12
from cryptography.x509.oid import NameOID

E = 65537


class Drbg:
    """ตัวสุ่มแบบกำหนดผลได้ (HMAC-SHA256 นับเลขต่อไปเรื่อย ๆ)"""

    def __init__(self, seed: bytes):
        self.key = hashlib.sha256(b"fuel-price-th/signing/v1|" + seed).digest()
        self.n = 0

    def bytes(self, k: int) -> bytes:
        out = b""
        while len(out) < k:
            out += hmac.new(self.key, self.n.to_bytes(8, "big"), hashlib.sha256).digest()
            self.n += 1
        return out[:k]

    def int_bits(self, bits: int) -> int:
        return int.from_bytes(self.bytes((bits + 7) // 8), "big") >> ((8 - bits % 8) % 8)


SMALL_PRIMES = [p for p in range(3, 2000) if all(p % d for d in range(2, int(p**0.5) + 1))]


def is_probable_prime(n: int, rng: Drbg, rounds: int = 48) -> bool:
    if n < 2:
        return False
    for p in SMALL_PRIMES:
        if n % p == 0:
            return n == p
    d, s = n - 1, 0
    while d % 2 == 0:
        d //= 2
        s += 1
    for _ in range(rounds):
        a = 2 + rng.int_bits(n.bit_length() + 64) % (n - 3)
        x = pow(a, d, n)
        if x in (1, n - 1):
            continue
        for _ in range(s - 1):
            x = pow(x, 2, n)
            if x == n - 1:
                break
        else:
            return False
    return True


def gen_prime(bits: int, rng: Drbg) -> int:
    while True:
        c = rng.int_bits(bits) | (0b11 << (bits - 2)) | 1  # 2 บิตบนสุดเป็น 1 ให้ n ได้ 2048 บิตพอดี
        if (c - 1) % E != 0 and is_probable_prime(c, rng):
            return c


def make_key(seed: bytes) -> rsa.RSAPrivateKey:
    rng = Drbg(seed)
    p = gen_prime(1024, rng)
    q = gen_prime(1024, rng)
    while q == p:
        q = gen_prime(1024, rng)
    if p < q:
        p, q = q, p
    phi = (p - 1) * (q - 1)
    d = pow(E, -1, phi)
    nums = rsa.RSAPrivateNumbers(
        p=p, q=q, d=d,
        dmp1=rsa.rsa_crt_dmp1(d, p), dmq1=rsa.rsa_crt_dmq1(d, q), iqmp=rsa.rsa_crt_iqmp(p, q),
        public_numbers=rsa.RSAPublicNumbers(E, p * q),
    )
    return nums.private_key()


def make_cert(key: rsa.RSAPrivateKey) -> x509.Certificate:
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "FuelPriceTH")])
    utc = datetime.timezone.utc
    # ทุกช่องกำหนดตายตัว + ลายเซ็น RSA PKCS#1 v1.5 ไม่มีการสุ่ม -> ใบรับรองเดิมทุกครั้ง
    return (
        x509.CertificateBuilder()
        .subject_name(name)
        .issuer_name(name)
        .public_key(key.public_key())
        .serial_number(1)
        .not_valid_before(datetime.datetime(2026, 1, 1, tzinfo=utc))
        .not_valid_after(datetime.datetime(2076, 1, 1, tzinfo=utc))
        .sign(key, hashes.SHA256(), rsa_padding=padding.PKCS1v15())
    )


def main() -> int:
    seed = os.environ.get("SIGNING_SEED", "")
    if len(seed) < 12:
        print("SIGNING_SEED ต้องยาวอย่างน้อย 12 ตัวอักษร", file=sys.stderr)
        return 1
    out = sys.argv[1]
    password = os.environ["SIGNING_PASSWORD"].encode()
    key = make_key(seed.encode("utf-8"))
    cert = make_cert(key)
    data = pkcs12.serialize_key_and_certificates(
        b"fuelprice", key, cert, None, serialization.BestAvailableEncryption(password)
    )
    with open(out, "wb") as f:
        f.write(data)
    print("certificate SHA-256:", cert.fingerprint(hashes.SHA256()).hex(":"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
