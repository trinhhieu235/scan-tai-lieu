#!/usr/bin/env bash
# Tạo khóa ký "upload key" cho CH Play. Chạy 1 lần, CẤT GIỮ file .jks + mật khẩu ở nơi an toàn
# (mất khóa thì phải yêu cầu Google đặt lại upload key).
set -e
cd "$(dirname "$0")/.."
if [ -f upload-keystore.jks ]; then echo "Đã có upload-keystore.jks – không ghi đè."; exit 1; fi
read -r -s -p "Đặt mật khẩu khóa (>= 6 ký tự): " PW; echo
keytool -genkeypair -v -keystore upload-keystore.jks -storetype JKS -keyalg RSA -keysize 2048 \
  -validity 10000 -alias upload -storepass "$PW" -keypass "$PW" \
  -dname "CN=Scan Tai Lieu, C=VN"
cat > keystore.properties <<EOP
storeFile=upload-keystore.jks
storePassword=$PW
keyAlias=upload
keyPassword=$PW
EOP
echo "Xong. Đã tạo upload-keystore.jks và keystore.properties (cả hai đã nằm trong .gitignore)."
echo "Base64 để dán vào GitHub secret SIGNING_KEYSTORE_BASE64:"
base64 -w0 upload-keystore.jks 2>/dev/null || base64 upload-keystore.jks
echo
