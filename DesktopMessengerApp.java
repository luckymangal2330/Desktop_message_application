
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.Serializable;
import java.lang.reflect.Method;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import javax.swing.BorderFactory;
import javax.swing.JApplet;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

interface MessageContract {
    String formatForDisplay();
    boolean isValid();
}

class MessengerException extends Exception {
    public MessengerException(String message) {
        super(message);
    }
}

class InvalidMessageException extends MessengerException {
    public InvalidMessageException(String reason) {
        super("Invalid Message: " + reason);
    }
}

class StorageFullException extends MessengerException {
    public StorageFullException(int maxLimit) {
        super("Chat storage limit reached! Maximum allowed messages: " + maxLimit);
    }
}

abstract class AbstractMessage implements Serializable, MessageContract {
    private static final long serialVersionUID = 1L;

    protected Integer messageId;
    protected String sender;
    protected String receiver;
    protected Long timestamp;

    public AbstractMessage(Integer messageId, String sender, String receiver) {
        this.messageId = messageId;
        this.sender = sender;
        this.receiver = receiver;
        this.timestamp = Long.valueOf(System.currentTimeMillis());
    }

    public String getSender() {
        return this.sender;
    }

    public abstract String getContent();
}

class TextMessage extends AbstractMessage {
    private static final long serialVersionUID = 2L;
    private String textContent;

    public TextMessage(Integer messageId, String sender, String receiver, String textContent) {
        super(messageId, sender, receiver);
        this.textContent = textContent;
    }

    @Override
    public String getContent() {
        return this.textContent;
    }

    @Override
    public boolean isValid() {
        return (this.textContent != null && this.textContent.trim().length() > 0);
    }

    @Override
    public String formatForDisplay() {
        return "[Msg #" + this.messageId + "] " + this.sender + " -> " + this.receiver + ": " + this.textContent;
    }
}

class ChatStorageManager {
    private final TextMessage[] messageArchive;
    private int messageCount;
    private final String storageFileName;

    public ChatStorageManager(int capacity, String storageFileName) {
        this.messageArchive = new TextMessage[capacity];
        this.messageCount = 0;
        this.storageFileName = storageFileName;
    }

    public synchronized TextMessage recordMessage(String sender, String receiver, String text)
            throws InvalidMessageException, StorageFullException {

        if (text == null || text.trim().length() == 0) {
            throw new InvalidMessageException("Message text cannot be empty.");
        }

        if (this.messageCount >= this.messageArchive.length) {
            throw new StorageFullException(this.messageArchive.length);
        }

        Integer nextId = Integer.valueOf(this.messageCount + 1);
        TextMessage msg = new TextMessage(nextId, sender, receiver, text.trim());
        this.messageArchive[this.messageCount] = msg;
        this.messageCount++;

        return msg;
    }

    public synchronized void saveHistoryToFile() throws IOException {
        FileOutputStream fos = null;
        BufferedOutputStream bos = null;
        ObjectOutputStream oos = null;

        try {
            fos = new FileOutputStream(this.storageFileName);
            bos = new BufferedOutputStream(fos);
            oos = new ObjectOutputStream(bos);

            oos.writeInt(this.messageCount);

            for (int i = 0; i < this.messageCount; i++) {
                oos.writeObject(this.messageArchive[i]);
            }

            oos.flush();
        } finally {
            if (oos != null) {
                oos.close();
            }
        }
    }

    public synchronized String loadHistoryFromFile() throws IOException, ClassNotFoundException {
        File file = new File(this.storageFileName);

        if (!file.exists()) {
            return "No saved history file (" + this.storageFileName + ") found on disk.\n";
        }

        FileInputStream fis = null;
        BufferedInputStream bis = null;
        ObjectInputStream ois = null;
        StringBuilder builder = new StringBuilder();

        try {
            fis = new FileInputStream(file);
            bis = new BufferedInputStream(fis);
            ois = new ObjectInputStream(bis);

            int savedCount = ois.readInt();
            this.messageCount = 0;

            builder.append("--- Deserialized ").append(savedCount)
                   .append(" Messages from Disk ---\n");

            for (int i = 0; i < savedCount && i < this.messageArchive.length; i++) {
                Object obj = ois.readObject();

                if (obj instanceof TextMessage) {
                    this.messageArchive[i] = (TextMessage) obj;
                    this.messageCount++;
                    builder.append(this.messageArchive[i].formatForDisplay()).append("\n");
                }
            }

            builder.append("----------------------------------------------\n");

        } finally {
            if (ois != null) {
                ois.close();
            }
        }

        return builder.toString();
    }

    public synchronized int getMessageCount() {
        return this.messageCount;
    }
}

class ChatWindow extends JFrame {
    private final String currentUser;
    private final String remoteUser;
    private final ChatStorageManager storageManager;

    private final DataOutputStream pipeOut;
    private final DataInputStream pipeIn;

    private final JTextArea chatArea;
    private final JTextField inputField;
    private final JButton sendButton;
    private final JButton saveButton;
    private final JButton loadButton;
    private final JButton inspectButton;
    private final JLabel statusLabel;

    private PipeListenerThread listenerThread;
    private volatile boolean isRunning = true;

    public ChatWindow(
            String currentUser,
            String remoteUser,
            PipedOutputStream rawPipeOut,
            PipedInputStream rawPipeIn,
            ChatStorageManager storageManager,
            int xPos,
            int yPos) {

        super("Desktop Messenger - " + currentUser + " (Chatting with " + remoteUser + ")");

        this.currentUser = currentUser;
        this.remoteUser = remoteUser;
        this.storageManager = storageManager;

        this.pipeOut = new DataOutputStream(new BufferedOutputStream(rawPipeOut));
        this.pipeIn = new DataInputStream(new BufferedInputStream(rawPipeIn));

        this.setSize(480, 420);
        this.setLocation(xPos, yPos);
        this.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        this.setLayout(new BorderLayout(8, 8));

        JPanel headerPanel = new JPanel(new GridLayout(1, 2));
        headerPanel.setBackground(new Color(35, 65, 110));
        headerPanel.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));

        JLabel titleLabel = new JLabel("User: " + currentUser);
        titleLabel.setForeground(Color.WHITE);
        titleLabel.setFont(new Font("SansSerif", Font.BOLD, 14));

        this.statusLabel = new JLabel("Thread State: INITIALIZING", JLabel.RIGHT);
        this.statusLabel.setForeground(new Color(180, 230, 255));
        this.statusLabel.setFont(new Font("SansSerif", Font.PLAIN, 12));

        headerPanel.add(titleLabel);
        headerPanel.add(this.statusLabel);
        this.add(headerPanel, BorderLayout.NORTH);

        this.chatArea = new JTextArea();
        this.chatArea.setEditable(false);
        this.chatArea.setFont(new Font("Monospaced", Font.PLAIN, 13));
        this.chatArea.setLineWrap(true);
        this.chatArea.setWrapStyleWord(true);

        JScrollPane scrollPane = new JScrollPane(this.chatArea);
        this.add(scrollPane, BorderLayout.CENTER);

        JPanel southContainer = new JPanel(new GridLayout(2, 1, 4, 4));
        southContainer.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));

        JPanel inputPanel = new JPanel(new BorderLayout(6, 0));
        this.inputField = new JTextField();
        this.sendButton = new JButton("Send Message");

        inputPanel.add(this.inputField, BorderLayout.CENTER);
        inputPanel.add(this.sendButton, BorderLayout.EAST);

        JPanel utilityPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 2));

        this.saveButton = new JButton("Save History (Serialize)");
        this.loadButton = new JButton("Load History (Deserialize)");
        this.inspectButton = new JButton("JVM Reflection Info");

        utilityPanel.add(this.saveButton);
        utilityPanel.add(this.loadButton);
        utilityPanel.add(this.inspectButton);

        southContainer.add(inputPanel);
        southContainer.add(utilityPanel);

        this.add(southContainer, BorderLayout.SOUTH);

        ActionHandler handler = new ActionHandler();

        this.sendButton.addActionListener(handler);
        this.inputField.addActionListener(handler);
        this.saveButton.addActionListener(handler);
        this.loadButton.addActionListener(handler);
        this.inspectButton.addActionListener(handler);

        this.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                stopMessenger();
            }
        });

        startReceiverThread();
    }

    private void startReceiverThread() {
        this.listenerThread = new PipeListenerThread();
        this.listenerThread.setName("PipeListener-" + this.currentUser);
        this.listenerThread.start();
        this.statusLabel.setText("Thread: " + this.listenerThread.getState());
    }

    private void stopMessenger() {
        this.isRunning = false;

        try {
            this.pipeOut.close();
            this.pipeIn.close();
        } catch (IOException ignored) {
        }
    }

    private class ActionHandler implements ActionListener {
        @Override
        public void actionPerformed(ActionEvent event) {
            Object source = event.getSource();

            if (source == sendButton || source == inputField) {
                handleSendAction();
            } else if (source == saveButton) {
                handleSaveAction();
            } else if (source == loadButton) {
                handleLoadAction();
            } else if (source == inspectButton) {
                handleReflectionInspection();
            }
        }
    }

    private void handleSendAction() {
        String rawText = this.inputField.getText();

        try {
            TextMessage savedMsg = this.storageManager.recordMessage(
                    this.currentUser, this.remoteUser, rawText);

            this.chatArea.append(savedMsg.formatForDisplay() + "\n");

            this.pipeOut.writeUTF(savedMsg.formatForDisplay());
            this.pipeOut.flush();

            this.inputField.setText("");

        } catch (InvalidMessageException | StorageFullException customEx) {
            JOptionPane.showMessageDialog(
                    this,
                    customEx.getMessage(),
                    "Validation Error",
                    JOptionPane.WARNING_MESSAGE);

        } catch (IOException ioEx) {
            this.chatArea.append("[System Error] Pipe transmission failed: "
                    + ioEx.getMessage() + "\n");

        } finally {
            this.inputField.requestFocusInWindow();
        }
    }

    private void handleSaveAction() {
        try {
            this.storageManager.saveHistoryToFile();

            this.chatArea.append("[IO System] Serialized "
                    + this.storageManager.getMessageCount()
                    + " message objects to file.\n");

        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Failed to save: " + ex.getMessage());
        }
    }

    private void handleLoadAction() {
        try {
            String loadedReport = this.storageManager.loadHistoryFromFile();
            this.chatArea.append(loadedReport);

        } catch (IOException | ClassNotFoundException ex) {
            JOptionPane.showMessageDialog(this, "Failed to load: " + ex.getMessage());
        }
    }

    private void handleReflectionInspection() {
        Class<?> clazz = TextMessage.class;
        Method[] methods = clazz.getDeclaredMethods();

        StringBuilder sb = new StringBuilder();

        sb.append("[JVM Reflection] Inspecting Class: ")
          .append(clazz.getName()).append("\n");

        sb.append("Superclass: ")
          .append(clazz.getSuperclass().getName()).append("\n");

        sb.append("Declared Methods in Bytecode (")
          .append(methods.length).append("):\n");

        for (int i = 0; i < methods.length; i++) {
            sb.append("  * ").append(methods[i].getName())
              .append(" -> returns ")
              .append(methods[i].getReturnType().getSimpleName())
              .append("\n");
        }

        this.chatArea.append(sb.toString());
    }

    private class PipeListenerThread extends Thread {
        @Override
        public void run() {
            while (isRunning) {
                try {
                    final String incomingFormattedMsg = pipeIn.readUTF();

                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            chatArea.append(incomingFormattedMsg + "\n");
                            statusLabel.setText("Last Rx: Active (" + getState() + ")");
                        }
                    });

                } catch (IOException ex) {
                    if (isRunning) {
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override
                            public void run() {
                                statusLabel.setText("Thread State: TERMINATED");
                            }
                        });
                    }

                    break;
                }
            }
        }
    }
}

class MessengerStatusApplet extends JApplet {
    private JLabel infoLabel;

    @Override
    public void init() {
        String titleParam = getParameter("appTitle");

        if (titleParam == null) {
            titleParam = "Desktop Messenger Applet Mode";
        }

        getContentPane().setLayout(new FlowLayout());
        this.infoLabel = new JLabel(titleParam + " | Initialized");
        getContentPane().add(this.infoLabel);
    }

    @Override
    public void start() {
        this.infoLabel.setText(this.infoLabel.getText() + " [Status: RUNNING]");
    }

    @Override
    public void stop() {
        this.infoLabel.setText("Applet Stopped");
    }

    @Override
    public void destroy() {
        this.infoLabel = null;
    }
}

public class DesktopMessengerApp {

    public static class AppConfig {
        public static final int MAX_MESSAGES = 100;
        public static final String ARCHIVE_FILE = "chat_history.ser";
        public static final String USER_ONE = "Alice";
        public static final String USER_TWO = "Bob";
    }

    public static void main(String[] args) {
        try {
            final PipedOutputStream aliceOut = new PipedOutputStream();
            final PipedInputStream bobIn = new PipedInputStream(aliceOut);

            final PipedOutputStream bobOut = new PipedOutputStream();
            final PipedInputStream aliceIn = new PipedInputStream(bobOut);

            final ChatStorageManager sharedStorage = new ChatStorageManager(
                    AppConfig.MAX_MESSAGES,
                    AppConfig.ARCHIVE_FILE);

            SwingUtilities.invokeLater(new Runnable() {
                @Override
                public void run() {
                    ChatWindow aliceWindow = new ChatWindow(
                            AppConfig.USER_ONE,
                            AppConfig.USER_TWO,
                            aliceOut,
                            aliceIn,
                            sharedStorage,
                            60,
                            120);

                    ChatWindow bobWindow = new ChatWindow(
                            AppConfig.USER_TWO,
                            AppConfig.USER_ONE,
                            bobOut,
                            bobIn,
                            sharedStorage,
                            560,
                            120);

                    aliceWindow.setVisible(true);
                    bobWindow.setVisible(true);
                }
            });

        } catch (IOException pipeEx) {
            System.err.println("Failed to initialize Pipe Streams: " + pipeEx.getMessage());
        }
    }
}
