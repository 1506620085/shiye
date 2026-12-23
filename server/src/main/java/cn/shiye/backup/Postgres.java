package cn.shiye.backup;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** pg_dump 和 pg_restore 的连接参数与 JDBC 共用，口令不出现在命令行中。 */
final class Postgres {
    private final String host, database, user, password, bin, suffix;
    private final int port;

    Postgres(String url,String user,String password,String bin) {
        if (!url.startsWith("jdbc:postgresql://")) throw new IllegalArgumentException("PG_URL");
        var uri=URI.create(url.substring(5));
        if(uri.getHost()==null||uri.getUserInfo()!=null||uri.getFragment()!=null||
                !uri.getPath().matches("/[a-zA-Z0-9_-]{1,63}")) throw new IllegalArgumentException("PG_URL");
        host=uri.getHost();
        port=uri.getPort()<0?5432:uri.getPort();
        database=uri.getPath().substring(1);
        suffix=uri.getQuery()==null?"":uri.getQuery();
        if(!suffix.isEmpty()&&!suffix.matches("sslmode=(disable|allow|prefer|require|verify-ca|verify-full)"))
            throw new IllegalArgumentException("PG_URL_OPTIONS");
        this.user=user;
        this.password=password;
        this.bin=bin;
    }
    String url(String db) {
        return "jdbc:postgresql://"+host+":"+port+"/"+db+(suffix.isEmpty()?"":"?"+suffix);
    }
    Connection open(String name) throws SQLException {
        var props=new Properties();
        props.setProperty("user",user);
        props.setProperty("password",password);
        props.setProperty("connectTimeout","10");
        return DriverManager.getConnection(url(name),props);
    }
    String create(String prefix) throws SQLException {
        String name=prefix+UUID.randomUUID().toString().replace("-","");
        if(!name.matches("shiye_(scratch|restore)_[a-f0-9]{32}"))throw new IllegalArgumentException();
        try(var c=open(database);var st=c.createStatement()){
            st.execute("CREATE DATABASE "+name+" TEMPLATE template0");
        }
        return name;
    }
    void dropScratch(String name) throws SQLException {
        if(!name.matches("shiye_scratch_[a-f0-9]{32}"))throw new IllegalArgumentException();
        try(var c=open(database);var st=c.createStatement()){
            st.execute("DROP DATABASE "+name);
        }
    }
    void dump(Path path) throws Exception { run("pg_dump",database,path); }
    void restore(String name,Path path) throws Exception {
        if(!name.matches("shiye_(scratch|restore)_[a-f0-9]{32}"))throw new IllegalArgumentException();
        run("pg_restore",name,path);
    }
    private void run(String tool,String name,Path path) throws Exception {
        String executable=bin.isBlank()?tool:Path.of(bin,tool+(System.getProperty("os.name").startsWith("Windows")?".exe":"")).toString();
        var args=new ArrayList<>(List.of(executable,"--no-password","--host="+host.replace("[","").replace("]",""),
                "--port="+port,"--username="+user,"--dbname="+name));
        if(tool.equals("pg_dump"))args.addAll(List.of("--format=custom","--file="+path));
        else args.addAll(List.of("--single-transaction","--exit-on-error","--no-owner","--no-privileges",path.toString()));
        var command=new ProcessBuilder(args);
        var env=command.environment();
        env.keySet().removeIf(k->k.startsWith("RUSTFS_")||k.startsWith("SHIYE_")||
                k.startsWith("SPRING_")||k.startsWith("POSTGRES_")||k.equals("PGSERVICE")||k.equals("PGOPTIONS"));
        env.put("PGPASSWORD",password);
        if(!suffix.isEmpty())env.put("PGSSLMODE",suffix.substring(8));
        // 避免 SQL、文件名和凭据出现在应用日志与免登录管理页。
        var proc=command.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if(!proc.waitFor(Duration.ofHours(3).toSeconds(),TimeUnit.SECONDS))
                throw new IOException(tool+" timeout");
            if(proc.exitValue()!=0)throw new IOException(tool+" failed");
        } finally {
            if(proc.isAlive())proc.destroyForcibly().waitFor();
        }
    }
}
