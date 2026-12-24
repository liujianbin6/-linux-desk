/*
 * This file is auto-generated.  DO NOT MODIFY.
 */
package com.termux.x11;
// This interface is used by utility on termux side.
public interface ICmdEntryInterface extends android.os.IInterface
{
  /** Default implementation for ICmdEntryInterface. */
  public static class Default implements com.termux.x11.ICmdEntryInterface
  {
    @Override public android.os.ParcelFileDescriptor getXConnection() throws android.os.RemoteException
    {
      return null;
    }
    @Override public android.os.ParcelFileDescriptor getLogcatOutput() throws android.os.RemoteException
    {
      return null;
    }
    @Override public void reportFatalError(java.lang.String message) throws android.os.RemoteException
    {
    }
    @Override public void windowChanged(android.view.Surface surface) throws android.os.RemoteException
    {
    }
    @Override public void cursorWindowChanged(android.view.Surface surface) throws android.os.RemoteException
    {
    }
    @Override public boolean isProbing() throws android.os.RemoteException
    {
      return false;
    }
    @Override public void probeDrawn(int pixel) throws android.os.RemoteException
    {
    }
    @Override
    public android.os.IBinder asBinder() {
      return null;
    }
  }
  /** Local-side IPC implementation stub class. */
  public static abstract class Stub extends android.os.Binder implements com.termux.x11.ICmdEntryInterface
  {
    /** Construct the stub at attach it to the interface. */
    public Stub()
    {
      this.attachInterface(this, DESCRIPTOR);
    }
    /**
     * Cast an IBinder object into an com.termux.x11.ICmdEntryInterface interface,
     * generating a proxy if needed.
     */
    public static com.termux.x11.ICmdEntryInterface asInterface(android.os.IBinder obj)
    {
      if ((obj==null)) {
        return null;
      }
      android.os.IInterface iin = obj.queryLocalInterface(DESCRIPTOR);
      if (((iin!=null)&&(iin instanceof com.termux.x11.ICmdEntryInterface))) {
        return ((com.termux.x11.ICmdEntryInterface)iin);
      }
      return new com.termux.x11.ICmdEntryInterface.Stub.Proxy(obj);
    }
    @Override public android.os.IBinder asBinder()
    {
      return this;
    }
    @Override public boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) throws android.os.RemoteException
    {
      java.lang.String descriptor = DESCRIPTOR;
      if (code >= android.os.IBinder.FIRST_CALL_TRANSACTION && code <= android.os.IBinder.LAST_CALL_TRANSACTION) {
        data.enforceInterface(descriptor);
      }
      switch (code)
      {
        case INTERFACE_TRANSACTION:
        {
          reply.writeString(descriptor);
          return true;
        }
      }
      switch (code)
      {
        case TRANSACTION_getXConnection:
        {
          android.os.ParcelFileDescriptor _result = this.getXConnection();
          reply.writeNoException();
          _Parcel.writeTypedObject(reply, _result, android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
          break;
        }
        case TRANSACTION_getLogcatOutput:
        {
          android.os.ParcelFileDescriptor _result = this.getLogcatOutput();
          reply.writeNoException();
          _Parcel.writeTypedObject(reply, _result, android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
          break;
        }
        case TRANSACTION_reportFatalError:
        {
          java.lang.String _arg0;
          _arg0 = data.readString();
          this.reportFatalError(_arg0);
          reply.writeNoException();
          break;
        }
        case TRANSACTION_windowChanged:
        {
          android.view.Surface _arg0;
          _arg0 = _Parcel.readTypedObject(data, android.view.Surface.CREATOR);
          this.windowChanged(_arg0);
          reply.writeNoException();
          break;
        }
        case TRANSACTION_cursorWindowChanged:
        {
          android.view.Surface _arg0;
          _arg0 = _Parcel.readTypedObject(data, android.view.Surface.CREATOR);
          this.cursorWindowChanged(_arg0);
          reply.writeNoException();
          break;
        }
        case TRANSACTION_isProbing:
        {
          boolean _result = this.isProbing();
          reply.writeNoException();
          reply.writeInt(((_result)?(1):(0)));
          break;
        }
        case TRANSACTION_probeDrawn:
        {
          int _arg0;
          _arg0 = data.readInt();
          this.probeDrawn(_arg0);
          reply.writeNoException();
          break;
        }
        default:
        {
          return super.onTransact(code, data, reply, flags);
        }
      }
      return true;
    }
    private static class Proxy implements com.termux.x11.ICmdEntryInterface
    {
      private android.os.IBinder mRemote;
      Proxy(android.os.IBinder remote)
      {
        mRemote = remote;
      }
      @Override public android.os.IBinder asBinder()
      {
        return mRemote;
      }
      public java.lang.String getInterfaceDescriptor()
      {
        return DESCRIPTOR;
      }
      @Override public android.os.ParcelFileDescriptor getXConnection() throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        android.os.ParcelFileDescriptor _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          boolean _status = mRemote.transact(Stub.TRANSACTION_getXConnection, _data, _reply, 0);
          _reply.readException();
          _result = _Parcel.readTypedObject(_reply, android.os.ParcelFileDescriptor.CREATOR);
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      @Override public android.os.ParcelFileDescriptor getLogcatOutput() throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        android.os.ParcelFileDescriptor _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          boolean _status = mRemote.transact(Stub.TRANSACTION_getLogcatOutput, _data, _reply, 0);
          _reply.readException();
          _result = _Parcel.readTypedObject(_reply, android.os.ParcelFileDescriptor.CREATOR);
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      @Override public void reportFatalError(java.lang.String message) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          _data.writeString(message);
          boolean _status = mRemote.transact(Stub.TRANSACTION_reportFatalError, _data, _reply, 0);
          _reply.readException();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
      }
      @Override public void windowChanged(android.view.Surface surface) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          _Parcel.writeTypedObject(_data, surface, 0);
          boolean _status = mRemote.transact(Stub.TRANSACTION_windowChanged, _data, _reply, 0);
          _reply.readException();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
      }
      @Override public void cursorWindowChanged(android.view.Surface surface) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          _Parcel.writeTypedObject(_data, surface, 0);
          boolean _status = mRemote.transact(Stub.TRANSACTION_cursorWindowChanged, _data, _reply, 0);
          _reply.readException();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
      }
      @Override public boolean isProbing() throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        boolean _result;
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          boolean _status = mRemote.transact(Stub.TRANSACTION_isProbing, _data, _reply, 0);
          _reply.readException();
          _result = (0!=_reply.readInt());
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
        return _result;
      }
      @Override public void probeDrawn(int pixel) throws android.os.RemoteException
      {
        android.os.Parcel _data = android.os.Parcel.obtain();
        android.os.Parcel _reply = android.os.Parcel.obtain();
        try {
          _data.writeInterfaceToken(DESCRIPTOR);
          _data.writeInt(pixel);
          boolean _status = mRemote.transact(Stub.TRANSACTION_probeDrawn, _data, _reply, 0);
          _reply.readException();
        }
        finally {
          _reply.recycle();
          _data.recycle();
        }
      }
    }
    static final int TRANSACTION_getXConnection = (android.os.IBinder.FIRST_CALL_TRANSACTION + 0);
    static final int TRANSACTION_getLogcatOutput = (android.os.IBinder.FIRST_CALL_TRANSACTION + 1);
    static final int TRANSACTION_reportFatalError = (android.os.IBinder.FIRST_CALL_TRANSACTION + 2);
    static final int TRANSACTION_windowChanged = (android.os.IBinder.FIRST_CALL_TRANSACTION + 3);
    static final int TRANSACTION_cursorWindowChanged = (android.os.IBinder.FIRST_CALL_TRANSACTION + 4);
    static final int TRANSACTION_isProbing = (android.os.IBinder.FIRST_CALL_TRANSACTION + 5);
    static final int TRANSACTION_probeDrawn = (android.os.IBinder.FIRST_CALL_TRANSACTION + 6);
  }
  public static final java.lang.String DESCRIPTOR = "com.termux.x11.ICmdEntryInterface";
  public android.os.ParcelFileDescriptor getXConnection() throws android.os.RemoteException;
  public android.os.ParcelFileDescriptor getLogcatOutput() throws android.os.RemoteException;
  public void reportFatalError(java.lang.String message) throws android.os.RemoteException;
  public void windowChanged(android.view.Surface surface) throws android.os.RemoteException;
  public void cursorWindowChanged(android.view.Surface surface) throws android.os.RemoteException;
  public boolean isProbing() throws android.os.RemoteException;
  public void probeDrawn(int pixel) throws android.os.RemoteException;
  /** @hide */
  static class _Parcel {
    static private <T> T readTypedObject(
        android.os.Parcel parcel,
        android.os.Parcelable.Creator<T> c) {
      if (parcel.readInt() != 0) {
          return c.createFromParcel(parcel);
      } else {
          return null;
      }
    }
    static private <T extends android.os.Parcelable> void writeTypedObject(
        android.os.Parcel parcel, T value, int parcelableFlags) {
      if (value != null) {
        parcel.writeInt(1);
        value.writeToParcel(parcel, parcelableFlags);
      } else {
        parcel.writeInt(0);
      }
    }
  }
}
