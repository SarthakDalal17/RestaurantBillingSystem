package com.restaurant.billing;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Font;
import java.awt.Insets;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.*;
import java.io.*;
import java.text.DecimalFormat;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/*
 Final Restaurant Billing System
 - Features:
    * Persistent menu (menu.csv)
    * Add Menu Item / Remove Menu Item
    * Add to Order with Qty
    * Order table, Remove/Clear order
    * Generate Bill (with Print)
    * Save Transaction (transactions.csv with header)
    * Aggregates saved to aggregates.csv (daily/weekly/monthly)
    * Real-time dish preparation status area under buttons (3 steps)
 - Uses only syllabus concepts: Swing, Threads, File I/O, Collections, Exception handling
*/

class MenuItem {
    private final String code;
    private String name;
    private double price;

    public MenuItem(String code, String name, double price) {
        this.code = code; this.name = name; this.price = price;
    }
    public String getCode() { return code; }
    public String getName() { return name; }
    public double getPrice() { return price; }
    public void setName(String name) { this.name = name; }
    public void setPrice(double price) { this.price = price; }
}

class OrderItem {
    private final MenuItem menuItem;
    private int qty;
    public OrderItem(MenuItem m, int q) { this.menuItem = m; this.qty = q; }
    public MenuItem getMenuItem() { return menuItem; }
    public int getQty() { return qty; }
    public void setQty(int q) { this.qty = q; }
    public double getTotal() { return menuItem.getPrice() * qty; }
}

class Order {
    private final List<OrderItem> items = new ArrayList<>();
    private double discountPercent = 0.0;
    public void addItem(MenuItem m, int q) {
        for (OrderItem oi : items) {
            if (oi.getMenuItem().getCode().equals(m.getCode())) { oi.setQty(oi.getQty() + q); return; }
        }
        items.add(new OrderItem(m, q));
    }
    public void removeItem(String code) { items.removeIf(oi -> oi.getMenuItem().getCode().equals(code)); }
    public List<OrderItem> getItems() { return Collections.unmodifiableList(items); }
    public void clear() { items.clear(); discountPercent = 0.0; }
    public void setDiscountPercent(double p) { discountPercent = p; }
    public double getDiscountPercent() { return discountPercent; }
    public double getSubtotal() {
        double s=0; for (OrderItem oi: items) s += oi.getTotal(); return s;
    }
    public double getDiscountAmount() { return getSubtotal() * (discountPercent/100.0); }
}

class Money {
    private static final DecimalFormat df = new DecimalFormat("#0.00");
    public static String fmt(double v) { return df.format(v); }
}

class MenuManager {
    private final Map<String, MenuItem> menu = new LinkedHashMap<>();
    private final File menuFile = new File("menu.csv");
    private final AtomicInteger codeCounter = new AtomicInteger(5);

    public MenuManager() { loadOrCreateDefaults(); }

    private void loadOrCreateDefaults() {
        if (menuFile.exists()) loadFromFile();
        else {
            menu.put("M01", new MenuItem("M01","Margherita Pizza",250));
            menu.put("M02", new MenuItem("M02","Veg Burger",120));
            menu.put("M03", new MenuItem("M03","French Fries",90));
            menu.put("M04", new MenuItem("M04","Cold Coffee",80));
            menu.put("M05", new MenuItem("M05","Pasta Alfredo",220));
            persistMenu();
        }
    }

    public synchronized void addItem(MenuItem mi) {
        menu.put(mi.getCode(), mi);
        persistMenu();
    }

    public synchronized void removeItem(String code) {
        menu.remove(code);
        persistMenu();
    }

    public Collection<MenuItem> listItems() { return menu.values(); }

    public MenuItem findByCode(String code) { return menu.get(code); }

    private void loadFromFile() {
        menu.clear();
        try (BufferedReader br = new BufferedReader(new FileReader(menuFile))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                if (line.startsWith("code") || line.startsWith("Code")) continue;
                String[] p = splitCSV(line);
                if (p.length >= 3) {
                    menu.put(p[0], new MenuItem(p[0], p[1], Double.parseDouble(p[2])));
                    if (p[0].length()>1 && p[0].startsWith("M")) {
                        try {
                            int idx = Integer.parseInt(p[0].substring(1));
                            codeCounter.updateAndGet(v -> Math.max(v, idx));
                        } catch (Exception ignored) {}
                    }
                }
            }
        } catch (IOException e) {
            System.err.println("Failed to load menu.csv: " + e.getMessage());
        }
    }

    private void persistMenu() {
        try (PrintWriter pw = new PrintWriter(new BufferedWriter(new FileWriter(menuFile,false)))) {
            pw.println("code,name,price");
            for (MenuItem mi : menu.values()) {
                pw.println(escapeCSV(mi.getCode()) + "," + escapeCSV(mi.getName()) + "," + mi.getPrice());
            }
        } catch (IOException e) {
            System.err.println("Failed to persist menu: " + e.getMessage());
        }
    }

    public String nextCode() {
        int next = codeCounter.incrementAndGet();
        return String.format("M%02d", next);
    }

    private static String escapeCSV(String s) {
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            s = s.replace("\"", "\"\"");
            return "\"" + s + "\"";
        }
        return s;
    }
    private static String[] splitCSV(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i=0;i<line.length();i++) {
            char c = line.charAt(i);
            if (c == '"') { inQuotes = !inQuotes; continue; }
            if (c == ',' && !inQuotes) { out.add(cur.toString()); cur.setLength(0); } else cur.append(c);
        }
        out.add(cur.toString());
        return out.toArray(new String[0]);
    }
}

class Transaction {
    public final long timestamp;
    public final String itemsPart;
    public final double subtotal, discount, tax, total;
    public Transaction(long ts, String itemsPart, double subtotal, double discount, double tax, double total) {
        this.timestamp = ts; this.itemsPart = itemsPart; this.subtotal = subtotal; this.discount = discount; this.tax = tax; this.total = total;
    }
}
interface TransactionStore { void saveTransaction(Transaction t) throws IOException; }

class FileTransactionStore implements TransactionStore {
    private final File outFile = new File("transactions.csv");
    private final File aggregatesFile = new File("aggregates.csv");

    public FileTransactionStore() {
        try {
            if (!outFile.exists()) {
                try (PrintWriter pw = new PrintWriter(new FileWriter(outFile,false))) {
                    pw.println("timestamp,items,subtotal,discount,tax,total");
                }
            }
            if (!aggregatesFile.exists()) {
                try (PrintWriter pw = new PrintWriter(new FileWriter(aggregatesFile,false))) {
                    pw.println("period_type,period_value,total_sales,total_transactions");
                }
            }
        } catch (IOException e) {
            System.err.println("Init txn files failed: " + e.getMessage());
        }
    }

    @Override
    public synchronized void saveTransaction(Transaction t) throws IOException {
        try (PrintWriter pw = new PrintWriter(new BufferedWriter(new FileWriter(outFile,true)))) {
            String csv = String.join(",",
                    String.valueOf(t.timestamp),
                    escapeCSV(t.itemsPart),
                    Money.fmt(t.subtotal),
                    Money.fmt(t.discount),
                    Money.fmt(t.tax),
                    Money.fmt(t.total)
            );
            pw.println(csv);
        }
        updateAggregates(t);
    }

    private void updateAggregates(Transaction t) {
        Map<String, AggregateRecord> map = new LinkedHashMap<>();
        try {
            if (aggregatesFile.exists()) {
                try (BufferedReader br = new BufferedReader(new FileReader(aggregatesFile))) {
                    String line = br.readLine(); // header
                    while ((line = br.readLine()) != null) {
                        String[] p = line.split(",", -1);
                        if (p.length < 4) continue;
                        String key = p[0]+"|"+p[1];
                        double totalSales = Double.parseDouble(p[2]);
                        int txns = Integer.parseInt(p[3]);
                        map.put(key, new AggregateRecord(p[0], p[1], totalSales, txns));
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("Read aggregates failed: " + e.getMessage());
        }

        Date d = new Date(t.timestamp);
        Calendar c = Calendar.getInstance();
        c.setTime(d);
        String day = String.format("%1$tY-%1$tm-%1$td", d);
        String week = c.get(Calendar.YEAR) + "-W" + c.get(Calendar.WEEK_OF_YEAR);
        String month = String.format("%1$tY-%1$tm", d);

        updateMap(map, "daily", day, t.total);
        updateMap(map, "weekly", week, t.total);
        updateMap(map, "monthly", month, t.total);

        try (PrintWriter pw = new PrintWriter(new BufferedWriter(new FileWriter(aggregatesFile,false)))) {
            pw.println("period_type,period_value,total_sales,total_transactions");
            for (AggregateRecord ar : map.values()) {
                pw.println(ar.periodType + "," + escapeCSV(ar.periodValue) + "," + Money.fmt(ar.totalSales) + "," + ar.transactions);
            }
        } catch (IOException e) {
            System.err.println("Write aggregates failed: " + e.getMessage());
        }
    }

    private void updateMap(Map<String,AggregateRecord> map, String type, String value, double sale) {
        String key = type + "|" + value;
        AggregateRecord ar = map.get(key);
        if (ar == null) ar = new AggregateRecord(type, value, 0.0, 0);
        ar.totalSales += sale;
        ar.transactions += 1;
        map.put(key, ar);
    }

    private static class AggregateRecord {
        String periodType; String periodValue; double totalSales; int transactions;
        AggregateRecord(String p, String v, double s, int t) { periodType=p; periodValue=v; totalSales=s; transactions=t; }
    }

    private static String escapeCSV(String s) {
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            s = s.replace("\"", "\"\"");
            return "\"" + s + "\"";
        }
        return s;
    }
}

class TransactionLogger {
    private final TransactionStore store;
    public TransactionLogger(TransactionStore store) { this.store = store; }
    public void logAsync(Transaction t) {
        Thread th = new Thread(() -> {
            try { store.saveTransaction(t); }
            catch (IOException e) { System.err.println("Save txn failed: "+e.getMessage()); }
        }, "TxnLogger");
        th.start();
    }
}

public class RestaurantBilling {
    private static final double TAX_PERCENT = 5.0;
    private final JFrame frame;
    private final MenuManager menuManager = new MenuManager();
    private final Order currentOrder = new Order();
    private final TransactionLogger txnLogger = new TransactionLogger(new FileTransactionStore());

    private final DefaultTableModel menuTableModel = new DefaultTableModel(new Object[]{"Code","Name","Price"}, 0) {
        @Override public boolean isCellEditable(int r,int c){ return false; }
    };
    private final DefaultTableModel orderTableModel = new DefaultTableModel(new Object[]{"Code","Name","Qty","Rate","Amount"}, 0) {
        @Override public boolean isCellEditable(int r,int c){ return false; }
    };

    // UI fields
    private JTable menuTable;
    private JTable orderTable;
    private final JTextField txtQty = new JTextField("1",4);
    private final JTextField txtDiscountPercent = new JTextField("0",4);

    private final JLabel lblSubtotal = new JLabel("0.00");
    private final JLabel lblTax = new JLabel("0.00");
    private final JLabel lblDiscount = new JLabel("0.00");
    private final JLabel lblTotal = new JLabel("0.00");

    private final JTextArea dishStatusArea = new JTextArea(6,30);

    public RestaurantBilling() {
        frame = new JFrame("Restaurant Billing System");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setSize(980,620);
        frame.setLocationRelativeTo(null);
        initUI();
        refreshMenuTable();
        refreshOrderTable();
    }

    private void initUI() {
        JPanel left = new JPanel(new BorderLayout(8,8));
        left.setBorder(BorderFactory.createTitledBorder("Menu"));
        menuTable = new JTable(menuTableModel);
        menuTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);

        JPanel bottomLeft = new JPanel(new FlowLayout(FlowLayout.LEFT));
        bottomLeft.add(new JLabel("Qty:"));
        bottomLeft.add(txtQty);
        JButton btnAddToOrder = new JButton("Add to Order");
        JButton btnAddMenuItem = new JButton("Add Menu Item");
        JButton btnRemoveMenuItem = new JButton("Remove Menu Item");
        bottomLeft.add(btnAddToOrder);
        bottomLeft.add(btnAddMenuItem);
        bottomLeft.add(btnRemoveMenuItem);

        left.add(new JScrollPane(menuTable), BorderLayout.CENTER);
        left.add(bottomLeft, BorderLayout.SOUTH);

        JPanel right = new JPanel(new BorderLayout(8,8));
        right.setBorder(BorderFactory.createTitledBorder("Order"));
        orderTable = new JTable(orderTableModel);
        JPanel orderButtons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton btnRemoveSelected = new JButton("Remove Selected");
        JButton btnClearOrder = new JButton("Clear Order");
        orderButtons.add(btnRemoveSelected);
        orderButtons.add(btnClearOrder);

        JPanel topRightButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton btnGenerateBill = new JButton("Generate Bill");
        JButton btnSaveTransaction = new JButton("Save Transaction");
        topRightButtons.add(btnGenerateBill);
        topRightButtons.add(btnSaveTransaction);

        JPanel billingPanel = new JPanel(new GridLayout(5,2,6,6));
        billingPanel.add(new JLabel("Subtotal:"));
        billingPanel.add(lblSubtotal);
        billingPanel.add(new JLabel("Tax ("+TAX_PERCENT+"%):"));
        billingPanel.add(lblTax);
        billingPanel.add(new JLabel("Discount %:"));
        billingPanel.add(txtDiscountPercent);
        billingPanel.add(new JLabel("Discount Amt:"));
        billingPanel.add(lblDiscount);
        billingPanel.add(new JLabel("Total:"));
        billingPanel.add(lblTotal);

        dishStatusArea.setEditable(false);
        dishStatusArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane statusScroll = new JScrollPane(dishStatusArea);
        statusScroll.setBorder(BorderFactory.createTitledBorder("Dish Status"));

        right.add(orderButtons, BorderLayout.NORTH);
        right.add(new JScrollPane(orderTable), BorderLayout.CENTER);

        JPanel rightEast = new JPanel(new BorderLayout());
        rightEast.add(topRightButtons, BorderLayout.NORTH);
        rightEast.add(statusScroll, BorderLayout.CENTER);
        rightEast.add(billingPanel, BorderLayout.SOUTH);

        right.add(rightEast, BorderLayout.EAST);

        frame.getContentPane().setLayout(new GridLayout(1,2,8,8));
        frame.getContentPane().add(left);
        frame.getContentPane().add(right);

        // ---------- Listeners ----------
        btnAddToOrder.addActionListener(e -> {
            int sel = menuTable.getSelectedRow();
            if (sel == -1) { JOptionPane.showMessageDialog(frame, "Select a menu item first."); return; }
            try {
                int qty = parsePositiveInt(txtQty.getText().trim(), "Quantity must be positive integer.");
                String code = (String) menuTableModel.getValueAt(sel,0);
                MenuItem mi = menuManager.findByCode(code);
                if (mi == null) throw new Exception("Menu item not found");
                currentOrder.addItem(mi, qty);
                refreshOrderTable();
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(frame, ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
            }
        });

        btnAddMenuItem.addActionListener(e -> openAddMenuDialog());

        btnRemoveMenuItem.addActionListener(e -> {
            int sel = menuTable.getSelectedRow();
            if (sel == -1) { JOptionPane.showMessageDialog(frame, "Select a menu item to remove."); return; }
            String code = (String) menuTableModel.getValueAt(sel, 0);
            int confirm = JOptionPane.showConfirmDialog(frame, "Remove menu item " + code + "?", "Confirm Remove", JOptionPane.YES_NO_OPTION);
            if (confirm == JOptionPane.YES_OPTION) {
                menuManager.removeItem(code);
                refreshMenuTable();
            }
        });

        btnRemoveSelected.addActionListener(e -> {
            int sel = orderTable.getSelectedRow();
            if (sel == -1) { JOptionPane.showMessageDialog(frame, "Select order item to remove."); return; }
            String code = (String) orderTableModel.getValueAt(sel, 0);
            currentOrder.removeItem(code);
            refreshOrderTable();
        });

        btnClearOrder.addActionListener(e -> { currentOrder.clear(); refreshOrderTable(); dishStatusArea.setText(""); });

        txtDiscountPercent.addKeyListener(new KeyAdapter() {
            public void keyReleased(KeyEvent e) { applyDiscountAndRefresh(); }
        });

        btnGenerateBill.addActionListener(e -> {
            applyDiscountAndRefresh();
            String bill = buildBillText();
            JTextArea ta = new JTextArea(bill);
            ta.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            ta.setEditable(false);
            JPanel p = new JPanel(new BorderLayout());
            p.add(new JScrollPane(ta), BorderLayout.CENTER);
            JButton btnPrint = new JButton("Print");
            JButton btnClose = new JButton("Close");
            JPanel p2 = new JPanel(new FlowLayout(FlowLayout.RIGHT));
            p2.add(btnPrint); p2.add(btnClose);
            p.add(p2, BorderLayout.SOUTH);
            JDialog d = new JDialog(frame,"Bill", true);
            d.setContentPane(p);
            d.setSize(500,500);
            d.setLocationRelativeTo(frame);

            btnPrint.addActionListener(ev -> {
                try {
                    boolean ok = ta.print();
                    if (ok) JOptionPane.showMessageDialog(d, "Print job sent.");
                    else JOptionPane.showMessageDialog(d, "Print canceled or failed.");
                } catch (Exception ex) { JOptionPane.showMessageDialog(d, "Printing failed: "+ex.getMessage()); }
            });
            btnClose.addActionListener(ev -> d.dispose());
            d.setVisible(true);
        });

        btnSaveTransaction.addActionListener(e -> {
            try {
                applyDiscountAndRefresh();
                Transaction t = buildTransaction();
                txnLogger.logAsync(t);
                JOptionPane.showMessageDialog(frame, "Transaction saved.");
                currentOrder.clear();
                refreshOrderTable();
                dishStatusArea.setText("");
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(frame, ex.getMessage(), "Save Error", JOptionPane.ERROR_MESSAGE);
            }
        });
    }

    private void openAddMenuDialog() {
        JDialog dlg = new JDialog(frame, "Add Menu Item", true);
        dlg.setLayout(new BorderLayout(8,8));
        JPanel fields = new JPanel(new GridLayout(3,2,6,6));
        fields.add(new JLabel("Code (auto if blank):"));
        JTextField codeF = new JTextField();
        fields.add(codeF);
        fields.add(new JLabel("Name:"));
        JTextField nameF = new JTextField();
        fields.add(nameF);
        fields.add(new JLabel("Price:"));
        JTextField priceF = new JTextField();
        fields.add(priceF);

        JPanel previewP = new JPanel(new BorderLayout());
        previewP.setBorder(BorderFactory.createTitledBorder("Preview"));
        JLabel previewLabel = new JLabel("No item");
        previewLabel.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        previewP.add(previewLabel, BorderLayout.CENTER);

        KeyAdapter updater = new KeyAdapter() {
            public void keyReleased(KeyEvent e) {
                String cd = codeF.getText().trim();
                String nm = nameF.getText().trim();
                String pr = priceF.getText().trim();
                previewLabel.setText("<html><b>"+(cd.isEmpty()?"[code]":cd)+"</b> - "+(nm.isEmpty()?"[name]":nm)+" <br/> Price: "+(pr.isEmpty()?"0.00":pr)+"</html>");
            }
        };
        codeF.addKeyListener(updater); nameF.addKeyListener(updater); priceF.addKeyListener(updater);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton ok = new JButton("Add"); JButton cancel = new JButton("Cancel");
        btns.add(ok); btns.add(cancel);

        dlg.add(fields, BorderLayout.NORTH);
        dlg.add(previewP, BorderLayout.CENTER);
        dlg.add(btns, BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(frame);

        ok.addActionListener(e -> {
            String code = codeF.getText().trim();
            String name = nameF.getText().trim();
            String priceS = priceF.getText().trim();
            if (name.isEmpty() || priceS.isEmpty()) { JOptionPane.showMessageDialog(dlg, "Name and price required."); return; }
            try {
                double price = Double.parseDouble(priceS);
                if (price <= 0) throw new NumberFormatException();
                if (code.isEmpty()) code = menuManager.nextCode();
                menuManager.addItem(new MenuItem(code, name, price));
                refreshMenuTable();
                dlg.dispose();
            } catch (NumberFormatException ex) {
                JOptionPane.showMessageDialog(dlg, "Invalid price.");
            }
        });

        cancel.addActionListener(e -> dlg.dispose());
        dlg.setVisible(true);
    }

    private void applyDiscountAndRefresh() {
        try {
            double dp = Double.parseDouble(txtDiscountPercent.getText().trim());
            if (dp < 0) return;
            currentOrder.setDiscountPercent(dp);
            refreshOrderTable();
        } catch (Exception ignored) {}
    }

    private void refreshMenuTable() {
        menuTableModel.setRowCount(0);
        for (MenuItem mi : menuManager.listItems()) {
            menuTableModel.addRow(new Object[]{ mi.getCode(), mi.getName(), Money.fmt(mi.getPrice()) });
        }
    }

    private void refreshOrderTable() {
        orderTableModel.setRowCount(0);
        for (OrderItem oi : currentOrder.getItems()) {
            MenuItem mi = oi.getMenuItem();
            orderTableModel.addRow(new Object[]{
                    mi.getCode(),
                    mi.getName(),
                    oi.getQty(),
                    Money.fmt(mi.getPrice()),
                    Money.fmt(oi.getTotal())
            });
        }
        updateBillingLabels();
        updateDishPreparationStatus();
    }

    private void updateBillingLabels() {
        double subtotal = currentOrder.getSubtotal();
        double discount = currentOrder.getDiscountAmount();
        double tax = (subtotal - discount) * (TAX_PERCENT/100.0);
        double total = subtotal - discount + tax;
        lblSubtotal.setText(Money.fmt(subtotal));
        lblDiscount.setText(Money.fmt(discount));
        lblTax.setText(Money.fmt(tax));
        lblTotal.setText(Money.fmt(total));
    }

    private void updateDishPreparationStatus() {
        dishStatusArea.setText("");
        for (OrderItem oi : currentOrder.getItems()) {
            new Thread(() -> {
                try {
                    String name = oi.getMenuItem().getName();
                    appendStatus(name + " - Step 1: Starting...");
                    Thread.sleep(1500);
                    appendStatus(name + " - Step 2: Being prepared...");
                    Thread.sleep(2000);
                    appendStatus(name + " - Step 3: Ready to be served!");
                } catch (InterruptedException ignored) {}
            }).start();
        }
    }

    private void appendStatus(String text) {
        SwingUtilities.invokeLater(() -> {
            dishStatusArea.append(text + "\n");
            dishStatusArea.setCaretPosition(dishStatusArea.getDocument().getLength());
        });
    }

    private String buildBillText() {
        StringBuilder sb = new StringBuilder();
        sb.append("       My Restaurant\n");
        sb.append("       -------------------------\n");
        sb.append(String.format("%-6s %-20s %4s %8s\n", "Code", "Item", "Qty", "Amount"));
        for (OrderItem oi : currentOrder.getItems()) {
            sb.append(String.format("%-6s %-20s %4d %8s\n",
                    oi.getMenuItem().getCode(),
                    truncate(oi.getMenuItem().getName(),20),
                    oi.getQty(),
                    Money.fmt(oi.getTotal())));
        }
        sb.append("\n");
        sb.append(String.format("Subtotal: %10s\n", lblSubtotal.getText()));
        sb.append(String.format("Discount: %10s\n", lblDiscount.getText()));
        sb.append(String.format("Tax: %14s\n", lblTax.getText()));
        sb.append(String.format("TOTAL: %13s\n", lblTotal.getText()));
        sb.append("-------------------------------\n");
        sb.append("Thank you! Visit again.\n");
        return sb.toString();
    }

    private Transaction buildTransaction() throws Exception {
        if (currentOrder.getItems().isEmpty()) throw new Exception("Order is empty.");
        StringBuilder itemsPart = new StringBuilder();
        for (OrderItem oi : currentOrder.getItems()) {
            if (itemsPart.length()>0) itemsPart.append("|");
            itemsPart.append(oi.getMenuItem().getCode()).append(":").append(oi.getQty());
        }
        double subtotal = currentOrder.getSubtotal();
        double discount = currentOrder.getDiscountAmount();
        double tax = (subtotal - discount) * (TAX_PERCENT/100.0);
        double total = subtotal - discount + tax;
        return new Transaction(System.currentTimeMillis(), itemsPart.toString(), subtotal, discount, tax, total);
    }

    private static int parsePositiveInt(String s, String err) throws Exception {
        try {
            int v = Integer.parseInt(s);
            if (v <= 0) throw new Exception(err);
            return v;
        } catch (NumberFormatException ex) { throw new Exception(err); }
    }

    private static String truncate(String s, int n) { return s.length() <= n ? s : s.substring(0,n-3) + "..."; }

    public void show() { frame.setVisible(true); }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            RestaurantBilling app = new RestaurantBilling();
            app.show();
        });
    }
}
