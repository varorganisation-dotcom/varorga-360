"""Crée la clé de signature de l'appli (fichier PKCS12) sans avoir Java.

Usage : python make_keystore.py <fichier_sortie.p12> <mot_de_passe>
La clé ne doit JAMAIS aller sur le Drive ni dans le dépôt : elle est stockée
en secret GitHub (KEYSTORE_B64 + KEYSTORE_PASSWORD) et en copie de secours hors Drive.
"""
import datetime
import sys

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.hazmat.primitives.serialization import pkcs12
from cryptography.x509.oid import NameOID

out, password = sys.argv[1], sys.argv[2].encode()
key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
name = x509.Name([
    x509.NameAttribute(NameOID.COMMON_NAME, "VarOrga 360"),
    x509.NameAttribute(NameOID.ORGANIZATION_NAME, "Var Organisation"),
    x509.NameAttribute(NameOID.COUNTRY_NAME, "FR"),
])
now = datetime.datetime.now(datetime.timezone.utc)
cert = (
    x509.CertificateBuilder()
    .subject_name(name).issuer_name(name)
    .public_key(key.public_key())
    .serial_number(x509.random_serial_number())
    .not_valid_before(now)
    .not_valid_after(now + datetime.timedelta(days=365 * 30))
    .sign(key, hashes.SHA256())
)
enc = (
    serialization.PrivateFormat.PKCS12.encryption_builder()
    .kdf_rounds(50000)
    .key_cert_algorithm(pkcs12.PBES.PBESv1SHA1And3KeyTripleDESCBC)
    .hmac_hash(hashes.SHA1())
    .build(password)
)
with open(out, "wb") as f:
    f.write(pkcs12.serialize_key_and_certificates(b"varorga360", key, cert, None, enc))
print("Clé créée :", out)
