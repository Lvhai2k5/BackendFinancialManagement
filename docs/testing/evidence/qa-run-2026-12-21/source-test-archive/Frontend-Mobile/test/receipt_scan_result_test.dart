import 'package:finance_management/models/receipt_scan_result.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('maps backend OCR response to editable transaction suggestion', () {
    final result = ReceiptScanResult.fromJson({
      'transactionType': 'EXPENSE',
      'amount': 125000,
      'content': 'Cửa hàng A - Thực phẩm',
      'financialCategoryId': 3,
      'categoryName': 'Ăn uống',
      'rawData': 'TỔNG THANH TOÁN 125.000 đ',
    });

    expect(result.amount, 125000);
    expect(result.content, 'Cửa hàng A - Thực phẩm');
    expect(result.categoryId, 3);
    expect(result.rawData, 'TỔNG THANH TOÁN 125.000 đ');
  });

  test('leaves uncertain optional OCR fields empty', () {
    final result = ReceiptScanResult.fromJson({'rawData': 'HÓA ĐƠN'});
    expect(result.amount, isNull);
    expect(result.content, isNull);
    expect(result.categoryId, isNull);
  });
}
