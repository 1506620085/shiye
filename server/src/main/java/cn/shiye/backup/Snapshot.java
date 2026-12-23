package cn.shiye.backup;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.*;
import java.util.*;

public record Snapshot(String schema, Map<String,Table> tables, List<Original> originals) {
    public record Table(long rows,String sha256) {}
    public record Original(UUID id,String key,String mime,long bytes,String sha256) {
        void validate() {
            if(id==null||key==null||!key.matches("original/[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")||
                    bytes<=0||bytes>2147483648L||sha256==null||!sha256.matches("[0-9a-f]{64}")||
                    !Set.of("application/pdf","image/jpeg","image/png","image/webp","video/mp4","video/webm").contains(mime))
                throw new IllegalStateException("INVALID_ORIGINAL");
        }
    }
    static MessageDigest digest(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
    }
    private static final String REFERENCED="""
            EXISTS (SELECT 1 FROM item_files f WHERE f.asset_id=a.id)
            OR EXISTS (SELECT 1 FROM items i WHERE i.cover_asset_id=a.id)
            """;

    // 只从还原的归档读取。物品、活动、分类、文件顺序以及迁移历史均纳入稳定的逐表摘要。
    static Snapshot read(Connection connection) throws SQLException {
        var tables=new TreeMap<String,Table>();
        var originals=new ArrayList<Original>();
        final String schemaVersion;
        try(var st=connection.createStatement()){
            st.execute("SET TIME ZONE 'UTC'");
            st.execute("SET DateStyle='ISO, YMD'");
            try(var rs=st.executeQuery("SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1")){
                if(!rs.next())throw new SQLException("NO_SCHEMA");
                schemaVersion=rs.getString(1);
            }
            var order=Map.of("categories","id","items","id","item_files","item_id,position,asset_id",
                "item_activity","item_id","import_batches","id","import_rows","batch_id,seq",
                "import_categories","batch_id,category_id","flyway_schema_history","installed_rank","assets","id");
            for(var entry:order.entrySet()){
                var hash=digest();
                long count=0;
                // 恢复时会重建缩略图与巡检状态，只比对被引用原件的持久字段。
                String from=entry.getKey().equals("assets")
                    ? "(SELECT id,object_key,original_name,kind,mime,size_bytes,state,digest,created_at FROM assets a WHERE "+REFERENCED+")"
                    : entry.getKey();
                try(var rs=st.executeQuery("SELECT row_to_json(t)::text FROM "+from+" t ORDER BY "+entry.getValue())){
                    while(rs.next()){
                        hash.update(rs.getString(1).getBytes(StandardCharsets.UTF_8));
                        hash.update((byte)'\n');
                        count++;
                    }
                }
                tables.put(entry.getKey(),new Table(count,HexFormat.of().formatHex(hash.digest())));
            }
            try(var rs=st.executeQuery("""
                    SELECT id,object_key,mime,size_bytes,digest,state,integrity_issue
                    FROM assets a WHERE
                    """+REFERENCED+" ORDER BY id")){
                while(rs.next()){
                    if(!"attached".equals(rs.getString(6))||rs.getString(7)!=null)
                        throw new IllegalStateException("ORIGINAL_UNHEALTHY");
                    var row=new Original(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getLong(4),rs.getString(5));
                    row.validate();
                    originals.add(row);
                }
            }
        }
        return new Snapshot(schemaVersion,tables,originals);
    }

    // 仅限新建的隔离目标库。源实例分片会话、孤立对象清理及后台任务不能在新环境继续执行。
    static void prepareRestored(Connection c) throws SQLException {
        c.setAutoCommit(false);
        try(var st=c.createStatement()){
            st.executeUpdate("DELETE FROM uploads");
            st.executeUpdate("DELETE FROM asset_cleanup");
            st.executeUpdate("DELETE FROM assets a WHERE NOT ("+REFERENCED+")");
            st.executeUpdate("DELETE FROM storage_findings");
            st.executeUpdate("UPDATE storage_inventory SET requested_at=NULL,finished_at=NULL,last_error=false");
            st.executeUpdate("UPDATE backup_jobs SET state='cancelled',finished_at=now(),phase='恢复后终止旧任务' WHERE state IN ('queued','running')");
            st.executeUpdate("""
                    UPDATE assets SET thumbnail_key=NULL,thumbnail_attempts=0,thumbnail_due_at=now()
                    WHERE kind='photo' AND state='attached'
                    """);
            st.executeUpdate("UPDATE assets SET integrity_due_at=NULL,integrity_issue=NULL");
            c.commit();
        } catch(SQLException ex){c.rollback();throw ex;}
        finally{c.setAutoCommit(true);}
    }
}
