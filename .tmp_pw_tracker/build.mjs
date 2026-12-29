import {FileBlob,SpreadsheetFile} from '@oai/artifact-tool';
const wb=await SpreadsheetFile.importXlsx(await FileBlob.load('docs/testing/07_TEST_EXECUTION_VI_ALL_SCOPE.xlsx'));
const plan=wb.worksheets.getItem('Kế hoạch toàn tính năng');
plan.getRange('H20:H24').values=[
 ['2 Playwright UI PASS (API mocked); remainder not run'],
 ['1 Playwright UI PASS (API mocked); remainder not run'],
 ['1 Playwright UI PASS (API mocked); remainder not run'],
 ['1 Playwright UI PASS (API mocked); remainder not run'],
 ['1 Playwright UI PASS (API mocked); remainder not run'],
];
const run=wb.worksheets.getItem('Đợt chạy lại 20-12');
run.getRange('C12:G12').values=[[6,6,0,0,'6 Playwright Admin Web UI tests PASS using mocked API responses; live Backend integration not tested.']];
const pw=wb.worksheets.add('TC Playwright Web');
pw.getRange('A1:H1').merge();pw.getRange('A1').values=[['TC Playwright cho Admin Web – chạy với API giả lập']];
pw.getRange('A2:H2').merge();pw.getRange('A2').values=[['Các test xác minh luồng UI và request mapping của Web. Backend API được intercept/mocked; kết quả không chứng minh API/DB thật hoạt động.']];
pw.getRange('A4:H4').values=[['Test Case ID','Mục tiêu','Tiền điều kiện','Bước chạy','Dữ liệu vào','Kết quả mong đợi','Kết quả thực tế','Trạng thái']];
const cases=[
['TC_WEB_E2E_001','Chặn khách chưa đăng nhập khỏi trang quản trị','Không có access token trong localStorage','1. Mở /admin/accounts. 2. Quan sát URL và trang.','Không có token','Chuyển về /login và hiển thị form đăng nhập.','Chuyển /login; heading Đăng nhập hệ thống hiển thị.','PASS'],
['TC_WEB_E2E_002','Chặn tài khoản USER khỏi Admin Web','Access token giả lập hợp lệ với role USER','1. Mở /admin. 2. Quan sát trang đích.','JWT payload role=USER','Chuyển tới /web-for-admin và hiện thông báo không có quyền.','Chuyển /web-for-admin; thông báo khu vực quản trị hiển thị.','PASS'],
['TC_WEB_E2E_003','Hiển thị dashboard và tải lại theo khoảng ngày','Token giả lập ADMIN; dashboard API được mock','1. Mở /admin. 2. Kiểm tra số liệu. 3. Chọn 30 ngày.','Dashboard fixture 8 accounts; days=30','Render số liệu fixture; request tiếp theo có days=30.','Số tài khoản hiển thị; request dashboard days=30 được ghi nhận.','PASS'],
['TC_WEB_E2E_004','Yêu cầu xác nhận trước khi khóa tài khoản','Token giả lập ADMIN; account/list/stats API được mock','1. Mở /admin/accounts. 2. Bấm Khóa. 3. Xác nhận modal. 4. Bấm Khóa tài khoản.','Account ID 42, ACTIVE','Không gửi PATCH trước xác nhận; gửi đúng một PATCH sau xác nhận; modal đóng.','0 PATCH trước xác nhận; 1 PATCH sau xác nhận; modal đóng.','PASS'],
['TC_WEB_E2E_005','Mở ticket và gửi phản hồi','Token giả lập ADMIN; support APIs được mock','1. Mở /admin/support. 2. Chọn ticket. 3. Nhập phản hồi. 4. Gửi.','Ticket 91; phản hồi có nội dung','Gửi noteOfRespondent; UI hiển thị phản hồi và trạng thái RESPONDED.','Request chứa đúng note; UI hiển thị phản hồi fixture.','PASS'],
['TC_WEB_E2E_006','Lọc nhật ký theo hành động','Token giả lập ADMIN; log APIs được mock','1. Mở /admin/audit-log. 2. Chọn LOGIN.','actionType=LOGIN','Request danh sách log gửi actionType=LOGIN.','Request query actionType=LOGIN được ghi nhận.','PASS'],
];
pw.getRange('A5:H10').values=cases;
pw.getRange('A12:F12').merge();pw.getRange('A12').values=[['Tổng TC Playwright thực thi']];pw.getRange('G12:H12').values=[['6 PASS / 0 FAIL','Tổng hợp từ kết quả Playwright ngày 20/12/2026']];
pw.getRange('A1:H1').format={fill:'#17365D',font:{name:'Aptos',size:16,bold:true,color:'#FFFFFF'}};
pw.getRange('A2:H2').format={wrapText:true,font:{name:'Aptos',size:10}};
pw.getRange('A4:H4').format={fill:'#D9EAF7',font:{name:'Aptos',bold:true,color:'#17365D'},wrapText:true};
pw.getRange('A5:H10').format={wrapText:true,font:{name:'Aptos',size:10}};
pw.getRange('A12:H12').format={fill:'#E2F0D9',font:{name:'Aptos',bold:true},wrapText:true};
for(const [c,width] of [['A',19],['B',34],['C',42],['D',50],['E',35],['F',55],['G',55],['H',14]])pw.getRange(`${c}:${c}`).format.columnWidth=width;
pw.freezePanes.freezeRows(4);
const out=await SpreadsheetFile.exportXlsx(wb);await out.save('docs/testing/07_TEST_EXECUTION_VI_PLAYWRIGHT.xlsx');
console.log((await wb.inspect({kind:'workbook,sheet,formula',maxChars:2400})).ndjson);
console.log((await wb.inspect({kind:'region',sheetId:'TC Playwright Web',range:'A4:H12',maxChars:2400})).ndjson);
