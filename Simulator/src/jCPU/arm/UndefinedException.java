package jCPU.arm;

public class UndefinedException extends Exception {
	static final long serialVersionUID = 1;
	public UndefinedException() { super(); }
	public UndefinedException(String message) { super(message); }
	public UndefinedException(String message, Throwable e) { super(message, e); }
	public UndefinedException(Throwable e) { super(e); }
}
